import { execFileSync, spawn, type ChildProcess } from "node:child_process";
import { existsSync, readdirSync } from "node:fs";
import path from "node:path";

/**
 * Backend Spring des e2e : seul backend de l'application (E8b). Le jar construit par
 *   (cd backend && mvn -q package -DskipTests)
 * migre la base _e2e (profil migrate, comme en production), puis sert l'API sur SPRING_PORT pendant la suite, avec le
 * même secret de jeton local que le serveur Next.js. Seuls ce backend et le seed reçoivent l'URL de la base.
 */
export const SPRING_PORT = Number(process.env.E2E_SPRING_PORT ?? 8181);
/** Secrets locaux des e2e (jetons de développement, scellement des CRA) : jamais ceux d'un environnement réel. */
export const DEV_TOKEN_SECRET = "e2e-dev-token-secret-0123456789-abcdefghij";
export const AUTH_CODE_SECRET = "e2e-auth-code-secret-0123456789-abcdefghij";

/** Variables transmises au serveur Next.js : l'adresse du backend et le secret des jetons locaux, rien d'autre. */
export function springEnv(): Record<string, string> {
  return { BACKEND_URL: `http://localhost:${SPRING_PORT}`, BACKEND_DEV_TOKEN_SECRET: DEV_TOKEN_SECRET };
}

/** Jar du backend (chemin fixe du dépôt, jamais dérivé d'une entrée utilisateur). */
export function backendJar(): string {
  const dir = path.resolve(__dirname, "../backend/target");
  // nosemgrep: fs-outside-storage-module
  const jar = existsSync(dir) ? readdirSync(dir).find((f) => /^freelance-hub-backend-.*\.jar$/.test(f)) : undefined;
  if (!jar) throw new Error("Jar du backend absent : (cd backend && mvn -q package -DskipTests)");
  return path.join(dir, jar);
}

/** Connexion de Spring (forme JDBC, identifiants séparés) dérivée de l'URL postgresql:// de la base de test. */
export function jdbcEnv(databaseUrl: string): Record<string, string> {
  const u = new URL(databaseUrl);
  return {
    DATABASE_URL: `jdbc:postgresql://${u.host}${u.pathname}`,
    DATABASE_USER: decodeURIComponent(u.username),
    DATABASE_PASSWORD: decodeURIComponent(u.password),
  };
}

/** Migrations Flyway par le jar (profil migrate : applique les migrations puis s'arrête ; code non nul en cas d'échec). */
export function migrate(databaseUrl: string): void {
  execFileSync("java", ["-jar", backendJar(), "--spring.profiles.active=migrate"], {
    stdio: "inherit",
    env: { ...process.env, ...jdbcEnv(databaseUrl) },
  });
}

let child: ChildProcess | null = null;

export async function startSpring(databaseUrl: string): Promise<void> {
  child = spawn(
    "java",
    [
      "-jar",
      backendJar(),
      `--server.port=${SPRING_PORT}`,
      // E-mails journalisés seulement (jamais le SMTP_URL de l'environnement) ; le module notification reste actif
      // (envoi après commit, seul expéditeur). Relances quotidiennes non planifiées pendant la suite.
      "--freelancehub.mail.enabled=false",
      "--freelancehub.notification.reminders.enabled=false",
    ],
    {
      env: {
        ...process.env,
        ...jdbcEnv(databaseUrl),
        BACKEND_DEV_TOKEN_SECRET: DEV_TOKEN_SECRET,
        AUTH_CODE_SECRET,
      },
      stdio: ["ignore", "inherit", "inherit"],
      detached: false,
    },
  );
  const deadline = Date.now() + 120_000;
  while (Date.now() < deadline) {
    try {
      const res = await fetch(`http://localhost:${SPRING_PORT}/actuator/health`);
      if (res.ok) return;
    } catch {
      /* pas encore prêt */
    }
    if (child.exitCode !== null) throw new Error(`Le backend Spring s'est arrêté (code ${child.exitCode})`);
    await new Promise((r) => setTimeout(r, 1000));
  }
  throw new Error("Le backend Spring n'a pas démarré en 120 s");
}

export function stopSpring() {
  child?.kill("SIGTERM");
  child = null;
}
