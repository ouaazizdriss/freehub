import "server-only";
import { db } from "@/lib/db";
import { usesSpring } from "@/lib/backend/modules";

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
 * Événement de sécurité (connexions, refus d'accès, appels non autorisés) : journal d'audit
 * (entité « Security ») + ligne structurée sur la sortie d'erreur pour la supervision.
 * Ne doit jamais faire échouer la requête qui l'émet.
 * Module identity basculé (ADR-0030) : la ligne du journal d'audit est écrite par Spring, par le canal service ;
 * connexions, liaisons et déconnexions y sont journalisées par Spring lui-même.
 */
export async function securityEvent(action: string, details: { actorId?: string | null; [key: string]: unknown } = {}) {
  const { actorId = null, ...payload } = details;
  console.warn(JSON.stringify({ level: "security", action, actorId, ...payload, at: new Date().toISOString() }));
  if (usesSpring("identity")) {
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
    return;
  }
  try {
    await db.auditLog.create({
      data: { actorId, entity: "Security", entityId: actorId ?? "anonyme", action, payload: payload as object },
    });
  } catch {
    /* journalisation au mieux */
  }
}
