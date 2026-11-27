"use server";

import { refresh } from "next/cache";
import { z } from "zod";
import { calendarDate } from "@/lib/validation";
import { requireRole } from "@/lib/auth/dal";
import { MAX_ABSENCE_DAYS } from "@/lib/domain/absences";
import { daysBetween } from "@/lib/domain/alerts";
import { todayIso } from "@/lib/domain/calendar";
import type { FormState } from "@/app/(app)/freelances/actions";
import { backend } from "@/lib/backend/client";
import { formStateFromBackend } from "@/lib/backend/forms";

/**
 * Réponse du module absence de Spring : l'absence et les managers prévenus. Spring publie AbsenceDeclared /
 * AbsenceCancelled ; son module notification envoie l'avis aux managers après commit.
 */
type AbsenceOutcome = { id: string; managers: { name: string; email: string }[] };

const isoDate = calendarDate;

const declareSchema = z
  .object({
    kind: z.enum(["LEAVE", "UNAVAILABLE", "SICK"], "Type d'absence invalide"),
    start: isoDate,
    end: isoDate,
    comment: z
      .string()
      .trim()
      .max(300, "300 caractères maximum")
      .transform((v) => (v === "" ? null : v)),
  })
  .refine((a) => a.end >= a.start, { path: ["end"], message: "La fin précède le début" })
  .refine((a) => daysBetween(a.start, a.end) < MAX_ABSENCE_DAYS, { path: ["end"], message: `${MAX_ABSENCE_DAYS} jours maximum` });

/**
 * Déclaration d'absence par le freelance. Rétroactivité limitée à 31 jours (au-delà, le CRA du mois
 * est en principe clos) ; pas de chevauchement avec une absence déjà déclarée (contrôlé par Spring). Le manager de
 * chaque mission en cours est prévenu.
 */
export async function declareAbsence(_prev: FormState, data: FormData): Promise<FormState> {
  await requireRole(["FREELANCE"]);
  const parsed = declareSchema.safeParse(Object.fromEntries(data));
  if (!parsed.success) {
    const errors: Record<string, string> = {};
    for (const i of parsed.error.issues) errors[String(i.path[0] ?? "form")] ??= i.message;
    return { ok: false, message: "Vérifiez les champs signalés.", errors };
  }
  const a = parsed.data;
  if (daysBetween(a.start, todayIso()) > 31) {
    return { ok: false, message: "Déclaration rétroactive limitée à 31 jours.", errors: { start: "Trop ancienne" } };
  }
  let outcome: AbsenceOutcome;
  try {
    outcome = (await backend<AbsenceOutcome>("/api/absences", { method: "POST", json: a })).data;
  } catch (e) {
    return formStateFromBackend(e, "Fiche freelance introuvable.");
  }
  refresh();
  return {
    ok: true,
    message:
      outcome.managers.length > 0
        ? "Absence déclarée. Votre manager est prévenu."
        : "Absence déclarée (aucune mission en cours sur ces dates).",
  };
}

/** Annulation : par le freelance pour une absence qui n'a pas commencé, ou par l'admin (règles appliquées par Spring). */
export async function cancelAbsence(_prev: FormState, data: FormData): Promise<FormState> {
  await requireRole(["FREELANCE", "ADMIN"]);
  const id = z.string().min(1).safeParse(data.get("id"));
  if (!id.success) return { ok: false, message: "Absence introuvable." };
  try {
    await backend<AbsenceOutcome>(`/api/absences/${encodeURIComponent(id.data)}`, { method: "DELETE" });
  } catch (e) {
    return formStateFromBackend(e, "Absence introuvable.");
  }
  refresh();
  return { ok: true, message: "Absence annulée." };
}
