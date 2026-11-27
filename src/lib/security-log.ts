import "server-only";

/** Masque une adresse e-mail pour les journaux (c***@exemple.com). */
export function maskEmail(email: string | null | undefined): string {
  if (!email) return "—";
  const [local, domain] = email.split("@");
  return domain ? `${local.slice(0, 1)}***@${domain}` : "***";
}

/** Limites du canal service (ADR-0030, `POST /api/internal/security-events`) : valeurs tronquées pour être admises. */
const MAX_STRING = 256;
const MAX_LIST = 10;
const MAX_ITEM = 64;

/** Détails transmis à Spring : chaînes et listes tronquées aux limites du canal service, le reste tel quel. */
export function forwardableDetails(payload: Record<string, unknown>): Record<string, unknown> {
  return Object.fromEntries(
    Object.entries(payload).map(([key, value]) => [
      key,
      typeof value === "string"
        ? value.slice(0, MAX_STRING)
        : Array.isArray(value)
          ? value.slice(0, MAX_LIST).map((item) => String(item).slice(0, MAX_ITEM))
          : value,
    ]),
  );
}

/**
 * Événement de sécurité détecté par Next.js (refus de connexion, refus d'accès, requête intersite, échec de
 * révocation) : ligne structurée sur la sortie d'erreur pour la supervision, puis ligne du journal d'audit
 * (entité « Security ») écrite par Spring, par le canal service (ADR-0030). Connexions, liaisons et déconnexions
 * sont journalisées par Spring lui-même. Ne doit jamais faire échouer la requête qui l'émet.
 */
export async function securityEvent(action: string, details: { actorId?: string | null; [key: string]: unknown } = {}) {
  const { actorId = null, ...payload } = details;
  console.warn(JSON.stringify({ level: "security", action, actorId, ...payload, at: new Date().toISOString() }));
  try {
    // Import différé : le client du backend dépend de la session (auth.ts), qui journalise par ce module.
    const { backend } = await import("@/lib/backend/client");
    await backend("/api/internal/security-events", {
      method: "POST",
      service: true,
      json: { action, actorId, details: forwardableDetails(payload) },
    });
  } catch {
    console.warn(JSON.stringify({ level: "security", action: "SECURITY_EVENT_NOT_RECORDED", event: action }));
  }
}
