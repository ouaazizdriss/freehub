"use server";

import { refresh } from "next/cache";
import { z } from "zod";
import { calendarDate, isCalendarDate } from "@/lib/validation";
import { requireRole } from "@/lib/auth/dal";
import { REFERENTIAL_EDITORS } from "@/lib/queries/referential";
import { backend } from "@/lib/backend/client";
import { formStateFromBackend } from "@/lib/backend/forms";

/**
 * Écritures du référentiel (module referential de Spring) et dépôt des pièces (module compliance). Chaque action
 * contrôle le rôle puis valide son entrée ici ; Spring rejoue les règles métier (chevauchements, dates de mission, gel
 * des taux, unicité) sous verrou, journalise et renvoie les mêmes messages qu'avant la migration.
 */

/** État renvoyé aux formulaires (useActionState). */
export type FormState = { ok: boolean; message: string; errors?: Record<string, string>; id?: string } | null;

const isoDate = calendarDate;
const text = (max: number) => z.string().trim().max(max);
const optional = (max: number) =>
  z
    .string()
    .trim()
    .max(max)
    .transform((v) => (v === "" ? null : v));
/** Montant saisi en euros (virgule ou point décimal) → centimes entiers. */
const euros = z
  .string()
  .trim()
  .transform((v) => (v === "" ? NaN : Number(v.replace(/\s/g, "").replace(",", "."))))
  .refine((v) => Number.isFinite(v) && v >= 0 && v <= 100_000, "Montant invalide (0 à 100 000)")
  .transform((v) => Math.round(v * 100));

function fail(error: z.ZodError): FormState {
  const errors: Record<string, string> = {};
  for (const issue of error.issues) errors[String(issue.path[0] ?? "form")] ??= issue.message;
  return { ok: false, message: "Vérifiez les champs signalés.", errors };
}

const fields = (data: FormData) => Object.fromEntries([...data.entries()].filter(([, v]) => typeof v === "string"));

// ---------- Freelances ----------

const freelancerSchema = z.object({
  name: text(120).min(2, "Nom obligatoire"),
  email: z
    .email("E-mail invalide")
    .max(200)
    .transform((v) => v.toLowerCase()),
  jobTitle: text(120).min(2, "Intitulé du poste obligatoire"),
  company: optional(160),
  siret: optional(14).refine((v) => v === null || /^\d{14}$/.test(v), "SIRET : 14 chiffres"),
});

export async function createFreelancer(_prev: FormState, data: FormData): Promise<FormState> {
  await requireRole(REFERENTIAL_EDITORS);
  const parsed = freelancerSchema.safeParse(fields(data));
  if (!parsed.success) return fail(parsed.error);
  try {
    const { data: created } = await backend<{ id: string }>("/api/referential/freelancers", {
      method: "POST",
      json: parsed.data,
    });
    refresh();
    return { ok: true, message: "Freelance créé. Ajoutez maintenant son contrat.", id: created.id };
  } catch (e) {
    return formStateFromBackend(e);
  }
}

export async function updateFreelancer(_prev: FormState, data: FormData): Promise<FormState> {
  await requireRole(REFERENTIAL_EDITORS);
  const id = z.string().min(1).safeParse(data.get("id"));
  const parsed = freelancerSchema.safeParse(fields(data));
  if (!id.success) return { ok: false, message: "Freelance introuvable." };
  if (!parsed.success) return fail(parsed.error);
  try {
    await backend(`/api/referential/freelancers/${encodeURIComponent(id.data)}`, { method: "PUT", json: parsed.data });
    refresh();
    return { ok: true, message: "Fiche enregistrée." };
  } catch (e) {
    return formStateFromBackend(e, "Freelance introuvable.");
  }
}

/** Désactivation (départ) : le compte ne peut plus se connecter, ses sessions sont révoquées ; l'historique est conservé. */
export async function setFreelancerActive(_prev: FormState, data: FormData): Promise<FormState> {
  await requireRole(REFERENTIAL_EDITORS);
  const parsed = z.object({ id: z.string().min(1), active: z.enum(["true", "false"]) }).safeParse(fields(data));
  if (!parsed.success) return { ok: false, message: "Requête invalide." };
  const active = parsed.data.active === "true";
  try {
    await backend(`/api/referential/freelancers/${encodeURIComponent(parsed.data.id)}/active`, {
      method: "PATCH",
      json: { active },
    });
    refresh();
    return { ok: true, message: active ? "Compte réactivé." : "Compte désactivé." };
  } catch (e) {
    return formStateFromBackend(e);
  }
}

// ---------- Missions et bons de commande ----------

const missionSchema = z
  .object({
    name: text(120).min(2, "Nom obligatoire"),
    managerId: z.string().min(1, "Manager obligatoire"),
    country: z.enum(["MA", "FR"], "Pays non géré"),
    startDate: isoDate,
    endDate: isoDate,
  })
  .refine((m) => m.endDate >= m.startDate, { path: ["endDate"], message: "La fin précède le début" });

export async function createMission(_prev: FormState, data: FormData): Promise<FormState> {
  await requireRole(REFERENTIAL_EDITORS);
  const parsed = missionSchema.safeParse(fields(data));
  if (!parsed.success) return fail(parsed.error);
  try {
    await backend("/api/referential/missions", { method: "POST", json: parsed.data });
    refresh();
    return { ok: true, message: "Mission créée." };
  } catch (e) {
    return formStateFromBackend(e);
  }
}

const poSchema = z
  .object({
    missionId: z.string().min(1),
    number: text(40).regex(/^[A-Za-z0-9][A-Za-z0-9-_/]*$/, "Numéro : lettres, chiffres, - _ /"),
    budgetDays: z.coerce.number().positive("Budget > 0").max(10_000, "Budget trop élevé").multipleOf(0.5, "Par demi-journée"),
    currency: z.enum(["EUR", "MAD"], "Devise non gérée"),
    startDate: isoDate,
    endDate: isoDate,
  })
  .refine((p) => p.endDate >= p.startDate, { path: ["endDate"], message: "La fin précède le début" });

export async function createPurchaseOrder(_prev: FormState, data: FormData): Promise<FormState> {
  await requireRole(REFERENTIAL_EDITORS);
  const parsed = poSchema.safeParse(fields(data));
  if (!parsed.success) return fail(parsed.error);
  try {
    await backend("/api/referential/purchase-orders", { method: "POST", json: parsed.data });
    refresh();
    return { ok: true, message: "Bon de commande créé." };
  } catch (e) {
    return formStateFromBackend(e, "Mission introuvable.");
  }
}

// ---------- Contrats ----------

const contractSchema = z
  .object({
    freelancerId: z.string().min(1),
    missionId: z.string().min(1, "Mission obligatoire"),
    dailyRate: euros.refine((v) => v > 0, "TJM obligatoire"),
    overtimeRate: euros,
    onCallRate: euros,
    currency: z.enum(["EUR", "MAD"], "Devise non gérée"),
    startDate: isoDate,
    endDate: isoDate,
  })
  .refine((c) => c.endDate >= c.startDate, { path: ["endDate"], message: "La fin précède le début" });

export async function createContract(_prev: FormState, data: FormData): Promise<FormState> {
  await requireRole(REFERENTIAL_EDITORS);
  const parsed = contractSchema.safeParse(fields(data));
  if (!parsed.success) return fail(parsed.error);
  const c = parsed.data;
  try {
    await backend("/api/referential/contracts", {
      method: "POST",
      json: {
        freelancerId: c.freelancerId,
        missionId: c.missionId,
        dailyRateCents: c.dailyRate,
        overtimeRateCents: c.overtimeRate,
        onCallRateCents: c.onCallRate,
        currency: c.currency,
        startDate: c.startDate,
        endDate: c.endDate,
      },
    });
    refresh();
    return { ok: true, message: "Contrat créé." };
  } catch (e) {
    return formStateFromBackend(e, "Mission ou freelance introuvable.");
  }
}

/**
 * Modification d'un contrat : la date de fin (prolongation, fin anticipée) reste modifiable ;
 * les taux ne le sont plus dès qu'un CRA a été soumis sur ce contrat (créer un avenant = nouveau contrat).
 */
export async function updateContract(_prev: FormState, data: FormData): Promise<FormState> {
  await requireRole(REFERENTIAL_EDITORS);
  const parsed = z
    .object({ id: z.string().min(1), endDate: isoDate, dailyRate: euros, overtimeRate: euros, onCallRate: euros })
    .safeParse(fields(data));
  if (!parsed.success) return fail(parsed.error);
  const c = parsed.data;
  try {
    await backend(`/api/referential/contracts/${encodeURIComponent(c.id)}`, {
      method: "PATCH",
      json: { endDate: c.endDate, dailyRateCents: c.dailyRate, overtimeRateCents: c.overtimeRate, onCallRateCents: c.onCallRate },
    });
    refresh();
    return { ok: true, message: "Contrat enregistré." };
  } catch (e) {
    return formStateFromBackend(e, "Contrat introuvable.");
  }
}

// ---------- Pièces justificatives ----------

const MAX_DOCUMENT_BYTES = 4 * 1024 * 1024;

/**
 * Validité maximale crédible par type de pièce (en mois à compter du dépôt) : un freelance ne peut
 * pas se mettre « en règle » avec une date fantaisiste. Expiration obligatoire sauf Kbis.
 */
const MAX_VALIDITY_MONTHS = { URSSAF: 6, INSURANCE: 13, KBIS: 12, OTHER: 60 } as const;

const documentSchema = z
  .object({
    freelancerId: z.string().min(1).optional(),
    kind: z.enum(["URSSAF", "INSURANCE", "KBIS", "OTHER"], "Type de pièce invalide"),
    expiresAt: z
      .string()
      .trim()
      .transform((v) => (v === "" ? null : v))
      .refine((v) => v === null || isCalendarDate(v), "Date invalide"),
  })
  .superRefine((d, ctx) => {
    if (d.expiresAt === null) {
      if (d.kind === "URSSAF" || d.kind === "INSURANCE")
        ctx.addIssue({ code: "custom", path: ["expiresAt"], message: "Date d'expiration obligatoire" });
      return;
    }
    const today = new Date().toISOString().slice(0, 10);
    const max = new Date();
    max.setUTCMonth(max.getUTCMonth() + MAX_VALIDITY_MONTHS[d.kind]);
    if (d.expiresAt < today) ctx.addIssue({ code: "custom", path: ["expiresAt"], message: "Pièce déjà expirée" });
    else if (d.expiresAt > max.toISOString().slice(0, 10)) {
      ctx.addIssue({
        code: "custom",
        path: ["expiresAt"],
        message: `Validité max. ${MAX_VALIDITY_MONTHS[d.kind]} mois pour ce type de pièce`,
      });
    }
  });

/**
 * Dépôt d'une pièce : par le freelance pour lui-même, ou par l'admin pour n'importe quel freelance. Spring vérifie le
 * type réel du fichier (premiers octets), limite les dépôts par heure, stocke le fichier sous une clé générée et
 * journalise le dépôt.
 */
export async function uploadDocument(_prev: FormState, data: FormData): Promise<FormState> {
  await requireRole(["FREELANCE", "ADMIN"]);
  const parsed = documentSchema.safeParse(fields(data));
  if (!parsed.success) return fail(parsed.error);
  const file = data.get("file");
  if (!(file instanceof File) || file.size === 0)
    return { ok: false, message: "Choisissez un fichier.", errors: { file: "Fichier obligatoire" } };
  if (file.size > MAX_DOCUMENT_BYTES)
    return { ok: false, message: "Fichier trop lourd (4 Mo maximum).", errors: { file: "4 Mo maximum" } };
  const form = new FormData();
  if (parsed.data.freelancerId) form.set("freelancerId", parsed.data.freelancerId);
  form.set("kind", parsed.data.kind);
  form.set("expiresAt", parsed.data.expiresAt ?? "");
  form.set("file", file, file.name);
  try {
    await backend("/api/compliance/documents", { method: "POST", form });
    refresh();
    return { ok: true, message: "Pièce enregistrée." };
  } catch (e) {
    return formStateFromBackend(e, "Freelance introuvable.");
  }
}
