import "server-only";
import { backendFile, BackendError } from "@/lib/backend/client";
import { tooManyRequests } from "@/lib/rate-limit";

/** Fichier servi par le backend Spring (E5), mêmes statuts que les routes Next.js : 404, 429, 400. */
export async function springFile(path: string): Promise<Response> {
  try {
    return await backendFile(path);
  } catch (e) {
    if (!(e instanceof BackendError)) throw e;
    if (e.status === 404) return new Response("CRA introuvable", { status: 404 });
    if (e.status === 429) return tooManyRequests();
    if (e.status === 400) return new Response(e.detail, { status: 400 });
    if (e.status === 401) return new Response("Authentification requise", { status: 401 });
    if (e.status === 403) return new Response("Accès refusé", { status: 403 });
    throw e;
  }
}
