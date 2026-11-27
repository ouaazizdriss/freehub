import { db } from "@/lib/db";
import { authorize, fileName } from "@/lib/documents/http";
import { getFile } from "@/lib/storage";
import { limited, tooManyRequests } from "@/lib/rate-limit";
import { backendFile, BackendError } from "@/lib/backend/client";
import { usesSpring } from "@/lib/backend/modules";

/**
 * Export des données personnelles d'un freelance (droit d'accès / portabilité, RGPD art. 15 et 20).
 * Le freelance exporte ses propres données ; l'admin peut exporter celles de n'importe quel freelance
 * (?freelance=<id>). Les fichiers (pièces, signature) ne sont pas inclus : téléchargeables séparément.
 * Le journal inclut ses propres actions (avec leurs détails) et les actions de tiers sur ses objets
 * (décisions sur ses CRA, etc.), sans l'identité de ces tiers (SEC-12).
 */
export async function GET(request: Request) {
  const user = await authorize(["FREELANCE", "ADMIN"], request);
  if (user instanceof Response) return user;
  const requested = new URL(request.url).searchParams.get("freelance");
  // Module gdpr basculé (E7) : Spring applique la limite « rgpdExport », le périmètre (?freelance= ignoré pour un
  // freelance), compose l'export et écrit la ligne RGPD_EXPORT ; mêmes statuts qu'ici (404, 429).
  if (usesSpring("gdpr")) {
    const query = requested === null ? "" : `?freelancerId=${encodeURIComponent(requested)}`;
    try {
      return await backendFile(`/api/gdpr/export${query}`);
    } catch (e) {
      if (!(e instanceof BackendError)) throw e;
      if (e.status === 404) return new Response("Freelance introuvable", { status: 404 });
      if (e.status === 429) return tooManyRequests();
      if (e.status === 401) return new Response("Authentification requise", { status: 401 });
      if (e.status === 403) return new Response("Accès refusé", { status: 403 });
      throw e;
    }
  }
  if (await limited("rgpdExport", user.id)) return tooManyRequests();
  const where = user.role === "FREELANCE" ? { userId: user.id } : { id: requested ?? "" };

  const data = await db.freelancer.findFirst({
    where,
    select: {
      id: true,
      userId: true,
      jobTitle: true,
      company: true,
      siret: true,
      createdAt: true,
      user: { select: { name: true, email: true, role: true, active: true, createdAt: true } },
      contracts: {
        select: {
          startDate: true,
          endDate: true,
          dailyRateCents: true,
          overtimeHourlyRateCents: true,
          onCallRateCents: true,
          currency: true,
          mission: { select: { name: true } },
        },
      },
      timesheets: {
        orderBy: { month: "asc" },
        select: {
          month: true,
          status: true,
          dailyRateCents: true,
          overtimeHourlyRateCents: true,
          onCallRateCents: true,
          totalAbsenceHalfDays: true,
          submittedAt: true,
          validatedAt: true,
          rejectionReason: true,
          totalWorkHalfDays: true,
          totalOvertimeHours: true,
          totalOnCall: true,
          totalAmountCents: true,
          authCode: true,
          purchaseOrder: { select: { number: true } },
          days: {
            orderBy: { date: "asc" },
            select: {
              date: true,
              workHalfDays: true,
              absenceHalfDays: true,
              half: true,
              overtimeHours: true,
              onCall: true,
              comment: true,
              exceptionReason: true,
            },
          },
        },
      },
      absences: { select: { kind: true, startDate: true, endDate: true, comment: true, createdAt: true } },
      documents: { select: { kind: true, expiresAt: true, fileName: true, uploadedAt: true } },
      signature: { select: { uploadedAt: true, fileKey: true } },
    },
  });
  if (!data) return new Response("Freelance introuvable", { status: 404 });

  // Objets dont la personne est le sujet : décisions et actions de tiers sur ses CRA, absences, pièces.
  const [ownTimesheets, ownAbsences, ownDocuments] = await Promise.all([
    db.timesheet.findMany({ where: { freelancerId: data.id }, select: { id: true } }),
    db.absence.findMany({ where: { freelancerId: data.id }, select: { id: true } }),
    db.freelancerDocument.findMany({ where: { freelancerId: data.id }, select: { id: true } }),
  ]);
  const subjectIds = [data.id, ...[...ownTimesheets, ...ownAbsences, ...ownDocuments].map((x) => x.id)];
  const subjectUserId = data.userId;

  const [auditEntries, reminders, signatureFile] = await Promise.all([
    db.auditLog.findMany({
      where: {
        OR: [
          // Ses propres actions et événements de sécurité (avec leurs détails, dont l'adresse IP)
          { actorId: subjectUserId },
          // Actions de tiers sur ses objets (hors événements de sécurité, qui concernent leur auteur)
          { entityId: { in: subjectIds }, entity: { not: "Security" } },
        ],
      },
      orderBy: { createdAt: "asc" },
      select: { createdAt: true, entity: true, entityId: true, action: true, payload: true, actorId: true },
    }),
    db.reminderLog.findMany({ where: { freelancerId: data.id }, select: { month: true, kind: true, sentAt: true } }),
    data.signature ? getFile(data.signature.fileKey) : Promise.resolve(null),
  ]);
  const { signature, userId, ...rest } = data;
  // L'identité des tiers n'est pas exportée : seulement le fait que l'action vient d'un tiers.
  const auditTrail = auditEntries.map(({ actorId, ...entry }) => ({ ...entry, byYou: actorId === userId }));

  await db.auditLog.create({ data: { actorId: user.id, entity: "Freelancer", entityId: data.id, action: "RGPD_EXPORT" } });
  const body = JSON.stringify(
    {
      exportedAt: new Date().toISOString(),
      generator: "Freelance Hub",
      data: {
        ...rest,
        signature: signature
          ? { uploadedAt: signature.uploadedAt, imagePngBase64: signatureFile?.toString("base64") ?? null }
          : null,
        auditTrail,
        reminders,
      },
    },
    null,
    2,
  );
  return new Response(body, {
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Content-Disposition": `attachment; filename="${fileName("donnees", data.user.name)}.json"`,
      "Cache-Control": "private, no-store",
      "X-Content-Type-Options": "nosniff",
    },
  });
}
