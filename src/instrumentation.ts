/**
 * Vérification de la configuration au démarrage du serveur (production) : une configuration
 * dangereuse ou incomplète empêche le démarrage au lieu d'échouer plus tard, en pleine transaction.
 */
export function register() {
  if (process.env.NEXT_RUNTIME !== "nodejs" || process.env.NODE_ENV !== "production") return;
  const problems: string[] = [];
  const env = (name: string) => process.env[name]?.trim() ?? "";
  if (env("AUTH_SECRET").length < 32) problems.push("AUTH_SECRET absent ou trop court (32 caractères minimum)");
  if (env("AUTH_CODE_SECRET").length < 32) problems.push("AUTH_CODE_SECRET absent ou trop court (32 caractères minimum)");
  if (env("AUTH_CODE_SECRET") && env("AUTH_CODE_SECRET") === env("AUTH_SECRET"))
    problems.push("AUTH_CODE_SECRET doit être distinct de AUTH_SECRET");
  if (!/^https:\/\//.test(env("APP_URL"))) problems.push("APP_URL doit être l'URL HTTPS publique de l'application");
  if (!env("SMTP_URL")) problems.push("SMTP_URL absent : les notifications ne partiraient pas");
  if (env("CRON_SECRET").length < 32) problems.push("CRON_SECRET absent ou trop court (32 caractères minimum)");
  if (!env("AUTH_MICROSOFT_ENTRA_ID_ID") || !env("AUTH_MICROSOFT_ENTRA_ID_SECRET")) problems.push("SSO Entra ID non configuré");
  const dbProblem = databaseTransportProblem(env("DATABASE_URL"), env("DATABASE_ALLOW_PLAINTEXT") === "true");
  if (dbProblem) problems.push(dbProblem);
  if (problems.length > 0) throw new Error(`Configuration de production invalide :\n- ${problems.join("\n- ")}`);
}

const LOCAL_HOSTS = new Set(["localhost", "127.0.0.1", "[::1]", "::1"]);
const TLS_MODES = new Set(["require", "verify-ca", "verify-full"]);

/**
 * Base distante : TLS obligatoire (sslmode=require, verify-ca ou verify-full), sinon identifiants et
 * données circulent en clair (SEC-11). Exception : hôte local, ou réseau privé déclaré de confiance.
 */
function databaseTransportProblem(url: string, allowPlaintext: boolean): string | null {
  let parsed: URL;
  try {
    parsed = new URL(url);
  } catch {
    return "DATABASE_URL absente ou illisible";
  }
  if (LOCAL_HOSTS.has(parsed.hostname) || allowPlaintext) return null;
  const mode = parsed.searchParams.get("sslmode");
  return mode && TLS_MODES.has(mode)
    ? null
    : "DATABASE_URL vers un hôte distant sans sslmode=verify-full (ou require) : connexion non chiffrée";
}
