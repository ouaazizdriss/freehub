"use server";

import { refresh } from "next/cache";
import { z } from "zod";
import { requireRole } from "@/lib/auth/dal";
import { MAX_COMMENT_LENGTH, type SubmissionIssue } from "@/lib/domain/cra-editor";
import { backend } from "@/lib/backend/client";
import { daysPayload, timesheetError } from "@/lib/backend/timesheets";

const monthKey = z.string().regex(/^\d{4}-(0[1-9]|1[0-2])$/);
const text = z.string().max(MAX_COMMENT_LENGTH).nullable();

const daySchema = z.object({
  date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/),
  workHalfDays: z.int().min(0).max(2),
  absenceHalfDays: z.int().min(0).max(2),
  half: z.enum(["AM", "PM"]).nullable(),
  overtimeHours: z.int().min(0).max(24),
  onCall: z.boolean(),
  comment: text,
  exceptionReason: text,
});

const saveSchema = z.object({
  poId: z.string().min(1),
  month: monthKey,
  version: z.int().nonnegative().nullable(),
  days: z.array(daySchema).max(31),
});

const submitSchema = z.object({ poId: z.string().min(1), month: monthKey, version: z.int().nonnegative() });

export type ActionError =
  { ok: false; error: "INVALID"; issues: SubmissionIssue[] } | { ok: false; error: "CONFLICT" | "LOCKED" | "NOT_FOUND" };
export type SaveResult = { ok: true; version: number | null; savedAt: string } | ActionError;
export type SubmitResult = { ok: true } | ActionError;

/**
 * Autosave du brouillon par le module timesheet de Spring : remplace l'ensemble des journées du CRA du freelance
 * connecté (ses seuls CRA), avec les mêmes contrôles qu'à la saisie. Verrou optimiste : `version` doit correspondre à
 * celle en base (null = CRA pas encore créé) ; un contenu rejoué après une réponse perdue n'est pas un conflit.
 */
export async function saveDraft(input: z.input<typeof saveSchema>): Promise<SaveResult> {
  await requireRole(["FREELANCE"]);
  const parsed = saveSchema.safeParse(input);
  if (!parsed.success) return { ok: false, error: "INVALID", issues: [] };
  const { poId, month, version } = parsed.data;
  try {
    const { data } = await backend<{ version: number | null; savedAt: string }>("/api/timesheets/draft", {
      method: "PUT",
      json: { poId, month, version, days: daysPayload(parsed.data.days) },
    });
    return { ok: true, version: data.version, savedAt: data.savedAt };
  } catch (e) {
    return timesheetError(e);
  }
}

/**
 * Soumission par le module timesheet de Spring : rejoue tous les contrôles sur les données en base, fige les taux du
 * contrat et la signature, scelle le CRA, journalise la transition ; l'e-mail au manager part après commit (module
 * notification de Spring).
 */
export async function submitTimesheet(input: z.input<typeof submitSchema>): Promise<SubmitResult> {
  await requireRole(["FREELANCE"]);
  const parsed = submitSchema.safeParse(input);
  if (!parsed.success) return { ok: false, error: "INVALID", issues: [] };
  const { poId, month, version } = parsed.data;
  try {
    await backend("/api/timesheets/submit", { method: "POST", json: { poId, month, version } });
  } catch (e) {
    return timesheetError(e);
  }
  refresh();
  return { ok: true };
}
