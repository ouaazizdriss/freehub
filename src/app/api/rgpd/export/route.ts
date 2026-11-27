import { authorize, tooManyRequests } from "@/lib/documents/http";
import { backendFile, BackendError } from "@/lib/backend/client";

/**
 * Export des données personnelles d'un freelance (droit d'accès / portabilité, RGPD art. 15 et 20), composé par le
 * module gdpr de Spring. Le freelance exporte ses propres données ; l'admin peut exporter celles de n'importe quel
 * freelance (?freelance=<id>, ignoré pour un freelance). Spring applique la limite « rgpdExport » et écrit la ligne
 * RGPD_EXPORT du journal. Les fichiers (pièces) ne sont pas inclus : téléchargeables séparément ; la signature l'est.
 * Le journal inclut ses propres actions (avec leurs détails) et les actions de tiers sur ses objets (décisions sur ses
 * CRA, etc.), sans l'identité de ces tiers (SEC-12).
 */
export async function GET(request: Request) {
  const user = await authorize(["FREELANCE", "ADMIN"], request);
  if (user instanceof Response) return user;
  const requested = new URL(request.url).searchParams.get("freelance");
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
