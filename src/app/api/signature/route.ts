import { authorize } from "@/lib/documents/http";
import { backendFile, BackendError } from "@/lib/backend/client";

/** Signature du freelance connecté (aperçu dans l'écran de saisie), servie par Spring. Jamais celle d'un autre. */
export async function GET(request: Request) {
  const user = await authorize(["FREELANCE"], request);
  if (user instanceof Response) return user;
  try {
    return await backendFile("/api/compliance/signature");
  } catch (e) {
    if (e instanceof BackendError && e.status === 404) return new Response("Aucune signature", { status: 404 });
    throw e;
  }
}
