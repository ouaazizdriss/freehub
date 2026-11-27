import { authorize, isRecordId, tooManyRequests } from "@/lib/documents/http";
import { backendFile, BackendError } from "@/lib/backend/client";

/**
 * Téléchargement d'une pièce justificative : le freelance titulaire, l'admin, ou un manager de son périmètre. Spring
 * applique le périmètre (404 hors périmètre) et les en-têtes stricts (pièce jointe, type explicite, nosniff, sandbox).
 * Identifiant vérifié avant l'appel, statuts de Spring traduits : jamais de 500 pour une requête invalide (E8-SEC-13).
 */
export async function GET(request: Request, { params }: { params: Promise<{ id: string }> }) {
  const user = await authorize(["FREELANCE", "MANAGER", "ADMIN"], request);
  if (user instanceof Response) return user;
  const { id } = await params;
  if (!isRecordId(id)) return new Response("Identifiant de document invalide", { status: 400 });
  try {
    return await backendFile(`/api/compliance/documents/${encodeURIComponent(id)}`);
  } catch (e) {
    if (!(e instanceof BackendError)) throw e;
    if (e.status === 404) return new Response("Document introuvable", { status: 404 });
    if (e.status === 400) return new Response("Requête invalide", { status: 400 });
    if (e.status === 429) return tooManyRequests();
    if (e.status === 401) return new Response("Authentification requise", { status: 401 });
    if (e.status === 403) return new Response("Accès refusé", { status: 403 });
    throw e;
  }
}
