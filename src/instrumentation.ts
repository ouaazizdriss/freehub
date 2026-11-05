/**
 * Vérification de la configuration au démarrage du serveur (production) : une configuration
 * dangereuse ou incomplète empêche le démarrage au lieu d'échouer plus tard, en pleine transaction.
 */
export function register(): void | Promise<void> {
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
  return verifyDatabaseRole(env("DATABASE_URL"));
}

/**
 * Le rôle de connexion de l'application ne doit être ni superutilisateur, ni propriétaire des tables :
 * l'un comme l'autre peut désactiver les triggers qui verrouillent les CRA (SEC-02, prisma/roles.sql).
 * Base injoignable au démarrage : avertissement seulement (l'application échouera de toute façon).
 */
export async function verifyDatabaseRole(connectionString: string): Promise<void> {
  const { Client } = (await import("pg")).default;
  const client = new Client({ connectionString });
  let row: { rolsuper: boolean; owned: number } | undefined;
  try {
    await client.connect();
    const res = await client.query<{ rolsuper: boolean; owned: number }>(
      `SELECT r.rolsuper,
              (SELECT count(*)::int FROM pg_tables WHERE schemaname = current_schema() AND tableowner = current_user) AS owned
         FROM pg_roles r WHERE r.rolname = current_user`,
    );
    row = res.rows[0];
  } catch {
    console.warn("[config] Rôle de la base non vérifié : base injoignable au démarrage.");
    return;
  } finally {
    await client.end().catch(() => {});
  }
  if (row?.rolsuper || (row?.owned ?? 0) > 0) {
    throw new Error(
      "Configuration de production invalide :\n- le rôle de DATABASE_URL est superutilisateur ou propriétaire des tables : " +
        "utiliser le rôle fh_app (prisma/roles.sql)",
    );
  }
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
