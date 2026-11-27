import { serviceScope } from "@/lib/backend/scope";

/**
 * Démarrage en production (runtime Node.js seulement) : configuration refusée = problèmes journalisés, sans leurs
 * valeurs, puis arrêt du processus (code 1) plutôt qu'un serveur qui répond 500 à chaque requête (E8-SEC-13).
 */
export function refuseInvalidProductionConfig(): void {
  try {
    checkProductionConfig();
  } catch (e) {
    console.error(e instanceof Error ? e.message : "Configuration de production invalide");
    process.exit(1);
  }
}

/**
 * Configuration de production du serveur Next.js, vérifiée au démarrage par `register()` (src/instrumentation.ts) :
 * secrets, SSO, portée de l'API et transport vers le backend Spring (SEC-11). Lève une erreur qui liste les problèmes ;
 * les messages citent les variables, jamais leurs valeurs.
 */
export function checkProductionConfig(): void {
  const problems: string[] = [];
  const env = (name: string) => process.env[name]?.trim() ?? "";
  if (env("AUTH_SECRET").length < 32) problems.push("AUTH_SECRET absent ou trop court (32 caractères minimum)");
  if (!/^https:\/\//.test(env("APP_URL"))) problems.push("APP_URL doit être l'URL HTTPS publique de l'application");
  if (!env("AUTH_MICROSOFT_ENTRA_ID_ID") || !env("AUTH_MICROSOFT_ENTRA_ID_SECRET")) problems.push("SSO Entra ID non configuré");
  // Jeton d'accès de l'utilisateur et jeton de service pour l'API Spring (ADR-0025, ADR-0030).
  if (!serviceScope(env("BACKEND_API_SCOPE")))
    problems.push("BACKEND_API_SCOPE absent ou illisible (<URI de l'API>/<portée>) : obligatoire pour appeler le backend");
  const backendProblem = backendTransportProblem(env("BACKEND_URL"), env("BACKEND_ALLOW_PLAINTEXT") === "true");
  if (backendProblem) problems.push(backendProblem);
  if (problems.length > 0) throw new Error(`Configuration de production invalide :\n- ${problems.join("\n- ")}`);
}

const LOCAL_HOSTS = new Set(["localhost", "127.0.0.1", "[::1]", "::1"]);

/**
 * Backend Spring distant : HTTPS obligatoire, sinon les jetons d'accès des utilisateurs et le jeton de service
 * circulent en clair (même exigence que SEC-11 pour la base). Exception : hôte local, ou réseau privé déclaré de
 * confiance (BACKEND_ALLOW_PLAINTEXT=true).
 */
function backendTransportProblem(url: string, allowPlaintext: boolean): string | null {
  let parsed: URL;
  try {
    parsed = new URL(url);
  } catch {
    return "BACKEND_URL absente ou illisible (URL du backend Spring)";
  }
  if (parsed.protocol === "https:") return null;
  if (parsed.protocol !== "http:") return "BACKEND_URL doit être une URL http(s)";
  return LOCAL_HOSTS.has(parsed.hostname) || allowPlaintext
    ? null
    : "BACKEND_URL vers un hôte distant sans HTTPS : jetons transmis en clair (ou BACKEND_ALLOW_PLAINTEXT=true sur un réseau privé de confiance)";
}
