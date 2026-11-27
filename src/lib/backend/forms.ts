import "server-only";
import { BackendError } from "./client";

/** État de formulaire (même forme que FormState des Server Actions). */
export type BackendFormState = { ok: boolean; message: string; errors?: Record<string, string>; id?: string };

/**
 * Erreur métier ou de validation renvoyée par Spring (RFC 9457) → état de formulaire, avec les mêmes messages
 * que l'implémentation Next.js. Les autres erreurs (401, 403, 5xx) sont relancées.
 */
export function formStateFromBackend(e: unknown, notFound = "Enregistrement introuvable : rechargez la page."): BackendFormState {
  if (!(e instanceof BackendError)) throw e;
  if (e.status === 404) return { ok: false, message: notFound };
  if (e.status !== 400 && e.status !== 409) throw e;
  if (e.errors.length === 0) return { ok: false, message: e.detail };
  const errors: Record<string, string> = {};
  for (const err of e.errors) errors[err.pointer.replace(/^\//, "").split("/")[0] || "form"] ??= err.message;
  return { ok: false, message: e.detail, errors };
}
