import { authorize } from "@/lib/documents/http";
import { springFile } from "@/lib/documents/spring-file";

/** Export Excel d'un CRA (détail par jour + synthèse), généré par le module documents de Spring (limite « xlsx »). */
export async function GET(request: Request, { params }: { params: Promise<{ id: string }> }) {
  const user = await authorize(undefined, request);
  if (user instanceof Response) return user;
  const { id } = await params;
  return springFile(`/api/documents/timesheets/${encodeURIComponent(id)}.xlsx`);
}
