import { authorize } from "@/lib/documents/http";
import { springFile } from "@/lib/documents/spring-file";

/**
 * PDF officiel d'un CRA (aperçu inline ; ?telecharger=1 pour un téléchargement), généré par le module documents de
 * Spring, qui applique périmètre, limite « pdf », scellement et journal du téléchargement.
 */
export async function GET(request: Request, { params }: { params: Promise<{ id: string }> }) {
  const user = await authorize(undefined, request);
  if (user instanceof Response) return user;
  const { id } = await params;
  const download = new URL(request.url).searchParams.has("telecharger");
  return springFile(`/api/documents/timesheets/${encodeURIComponent(id)}.pdf${download ? "?download=1" : ""}`);
}
