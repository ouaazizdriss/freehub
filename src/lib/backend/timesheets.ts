import "server-only";
import type { EditableDay, SubmissionIssue } from "@/lib/domain/cra-editor";
import { BackendError } from "./client";

/**
 * Traduction des réponses du module timesheet (Spring) vers les résultats des Server Actions Next.js
 * (`saveDraft`, `submitTimesheet`, décisions) : mêmes codes INVALID / NOT_FOUND / CONFLICT / LOCKED.
 */
export type TimesheetActionError =
  | { ok: false; error: "INVALID"; issues: SubmissionIssue[] }
  | { ok: false; error: "CONFLICT" | "LOCKED" | "NOT_FOUND" };

export function timesheetError(e: unknown): TimesheetActionError {
  if (!(e instanceof BackendError)) throw e;
  if (e.status === 404) return { ok: false, error: "NOT_FOUND" };
  if (e.status === 412 || e.status === 428 || e.type === "/problems/conflict") return { ok: false, error: "CONFLICT" };
  if (e.type === "/problems/timesheet-locked") return { ok: false, error: "LOCKED" };
  if (e.status === 400) {
    const issues = Array.isArray(e.body.issues) ? (e.body.issues as SubmissionIssue[]) : [];
    return { ok: false, error: "INVALID", issues };
  }
  throw e;
}

/** Journées envoyées telles quelles (le serveur normalise et contrôle). */
export function daysPayload(days: readonly EditableDay[]) {
  return days.map((d) => ({
    date: d.date,
    workHalfDays: d.workHalfDays,
    absenceHalfDays: d.absenceHalfDays,
    half: d.half,
    overtimeHours: d.overtimeHours,
    onCall: d.onCall,
    comment: d.comment,
    exceptionReason: d.exceptionReason,
  }));
}
