import "server-only";
import { getCurrentUser, type CurrentUser } from "@/lib/auth/dal";
import type { Role } from "@/lib/domain/enums";
import { securityEvent } from "@/lib/security-log";

/**
 * Contrôle d'accès des Route Handlers : codes HTTP explicites plutôt qu'une redirection.
 * Les téléchargements ne sont servis qu'à une navigation de l'application elle-même (ou saisie
 * directe) : un lien ou une redirection depuis un autre site est refusé (en-tête Sec-Fetch-Site).
 * Le backend Spring applique ensuite le périmètre, les limites de débit et les en-têtes du fichier.
 */
export async function authorize(roles?: readonly Role[], request?: Request): Promise<CurrentUser | Response> {
  const site = request?.headers.get("sec-fetch-site");
  if (site && site !== "same-origin" && site !== "none") {
    await securityEvent("CROSS_SITE_REQUEST_BLOCKED", { path: request ? new URL(request.url).pathname : null, site });
    return new Response("Requête intersite refusée", { status: 403 });
  }
  const user = await getCurrentUser();
  if (!user) return new Response("Authentification requise", { status: 401 });
  if (roles && !roles.includes(user.role)) {
    await securityEvent("ACCESS_DENIED", {
      actorId: user.id,
      role: user.role,
      path: request ? new URL(request.url).pathname : null,
    });
    return new Response("Accès refusé", { status: 403 });
  }
  return user;
}

/**
 * Identifiant d'enregistrement transmis à Spring dans un chemin : UUID (identifiants créés par Spring et le seed) ou
 * cuid (données antérieures à la migration). Tout autre segment est refusé avant l'appel (E8-SEC-13) : ni chemin
 * encodé (`..%2F`), ni autre route de Spring sous le même préfixe (`mine`).
 */
const RECORD_ID = /^(?:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|c[a-z0-9]{24})$/i;

export function isRecordId(id: string): boolean {
  return RECORD_ID.test(id);
}

/** Limite de débit atteinte (429 du backend Spring), même réponse qu'avant la migration. */
export const tooManyRequests = () =>
  new Response("Trop de requêtes : réessayez dans quelques minutes.", { status: 429, headers: { "Retry-After": "60" } });
