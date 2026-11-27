import { authorize } from "@/lib/documents/http";
import { springFile } from "@/lib/documents/spring-file";

/**
 * Export mensuel multi-freelances (CRA soumis et validés), dans le périmètre de l'utilisateur : généré par le module
 * documents de Spring (limite « monthlyExport », scellement à la volée, ligne MONTHLY_XLSX du journal).
 */
export async function GET(request: Request) {
  const user = await authorize(["MANAGER", "ADMIN", "FINANCE"], request);
  if (user instanceof Response) return user;
  const mois = new URL(request.url).searchParams.get("mois");
  if (!mois?.match(/^(\d{4})-(0[1-9]|1[0-2])$/)) return new Response("Paramètre mois=AAAA-MM attendu", { status: 400 });
  return springFile(`/api/documents/monthly?month=${mois}`);
}
