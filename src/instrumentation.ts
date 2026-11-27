import { serviceScope } from "@/lib/backend/scope";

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
  // Module identity sur Spring (ADR-0025, ADR-0030) : jeton d'accès de l'utilisateur et jeton de service pour l'API.
  if (env("BACKEND_IDENTITY") === "spring" && !serviceScope(env("BACKEND_API_SCOPE")))
    problems.push("BACKEND_API_SCOPE absent ou illisible (<URI de l'API>/<portée>) : obligatoire avec BACKEND_IDENTITY=spring");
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
  type RoleCheck = { rolsuper: boolean; owned: number; super_member: boolean; owner_member: boolean; retention_member: boolean };
  let row: RoleCheck | undefined;
  try {
    await client.connect();
    // Privilèges directs ET hérités : un membre du propriétaire peut SET ROLE puis désactiver un trigger ;
    // un membre de fh_retention profite de l'échappatoire des verrous.
    const res = await client.query<RoleCheck>(
      `SELECT r.rolsuper,
              (SELECT count(*)::int FROM pg_catalog.pg_tables WHERE schemaname = current_schema() AND tableowner = current_user) AS owned,
              EXISTS (SELECT 1 FROM pg_catalog.pg_roles s WHERE s.rolsuper AND pg_catalog.pg_has_role(current_user, s.oid, 'MEMBER')) AS super_member,
              coalesce((SELECT pg_catalog.pg_has_role(current_user, t.tableowner, 'MEMBER') FROM pg_catalog.pg_tables t
                         WHERE t.schemaname = current_schema() AND t.tablename = 'Timesheet'), false) AS owner_member,
              (EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'fh_retention')
                 AND pg_catalog.pg_has_role(current_user, 'fh_retention', 'MEMBER')) AS retention_member
         FROM pg_catalog.pg_roles r WHERE r.rolname = current_user`,
    );
    row = res.rows[0];
  } catch {
    console.warn("[config] Rôle de la base non vérifié : base injoignable au démarrage.");
    return;
  } finally {
    await client.end().catch(() => {});
  }
  if (row?.rolsuper || (row?.owned ?? 0) > 0 || row?.super_member || row?.owner_member || row?.retention_member) {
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
