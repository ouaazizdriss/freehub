"use server";

import { refresh } from "next/cache";
import { z } from "zod";
import { requireRole } from "@/lib/auth/dal";
import { MAX_REJECTION_REASON, MIN_REJECTION_REASON } from "@/lib/domain/attention";
import { VALIDATION_DECIDERS } from "@/lib/queries/validation";
import { backend, BackendError } from "@/lib/backend/client";

export type DecisionResult = { ok: true } | { ok: false; error: "NOT_FOUND" | "CONFLICT" | "INVALID"; message?: string };

const decisionSchema = z.object({ id: z.string().min(1), version: z.int().nonnegative() });
const rejectSchema = decisionSchema.extend({
  reason: z.string().trim().min(MIN_REJECTION_REASON).max(MAX_REJECTION_REASON),
});

/**
 * Transition SUBMITTED → VALIDATED | REJECTED par le module timesheet de Spring, dans le périmètre du décideur.
 * La décision est conditionnée au statut et à la version lus (If-Match) : deux décisions concurrentes (deux managers,
 * double clic) ne peuvent pas s'appliquer toutes les deux. Scellement, journal et e-mail au freelance (après commit,
 * module notification) sont faits par Spring.
 */
async function decide(
  id: string,
  version: number,
  decision: { kind: "VALIDATE" } | { kind: "REJECT"; reason: string },
): Promise<DecisionResult> {
  try {
    await backend(`/api/timesheets/${encodeURIComponent(id)}/decision`, { method: "POST", ifMatch: version, json: decision });
    return { ok: true };
  } catch (e) {
    if (!(e instanceof BackendError)) throw e;
    if (e.status === 404) return { ok: false, error: "NOT_FOUND" };
    if (e.status === 412 || e.status === 409) return { ok: false, error: "CONFLICT" };
    if (e.status === 400) return { ok: false, error: "INVALID", message: e.detail };
    throw e;
  }
}

export async function validateTimesheet(input: z.input<typeof decisionSchema>): Promise<DecisionResult> {
  await requireRole(VALIDATION_DECIDERS);
  const parsed = decisionSchema.safeParse(input);
  if (!parsed.success) return { ok: false, error: "INVALID" };
  const result = await decide(parsed.data.id, parsed.data.version, { kind: "VALIDATE" });
  if (result.ok) refresh();
  return result;
}

export async function requestCorrection(input: z.input<typeof rejectSchema>): Promise<DecisionResult> {
  await requireRole(VALIDATION_DECIDERS);
  const parsed = rejectSchema.safeParse(input);
  if (!parsed.success) {
    return {
      ok: false,
      error: "INVALID",
      message: `Motif obligatoire (${MIN_REJECTION_REASON} à ${MAX_REJECTION_REASON} caractères).`,
    };
  }
  const { id, version, reason } = parsed.data;
  const result = await decide(id, version, { kind: "REJECT", reason });
  if (result.ok) refresh();
  return result;
}

/**
 * « Tout valider » : Spring relit lui-même la file (périmètre de l'utilisateur, 300 CRA au plus) et ne valide que les
 * CRA sans avertissement, chacun dans sa propre transaction avec contrôle de version. Les autres restent dans la file
 * pour un examen individuel.
 */
export async function validateAllClean(): Promise<{ validated: number; skipped: number; remaining: number }> {
  await requireRole(VALIDATION_DECIDERS);
  const { data } = await backend<{ validated: number; skipped: number; remaining: number }>("/api/timesheets/validate-clean", {
    method: "POST",
  });
  refresh();
  return { validated: data.validated, skipped: data.skipped, remaining: data.remaining };
}
