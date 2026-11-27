import { spawn, type ChildProcess } from "node:child_process";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import path from "node:path";

/**
 * Backend Spring pour les e2e de parité (plan 2.6, § 5.1) : E2E_SPRING=1 démarre le jar sur la base _e2e,
 * après la migration Prisma (Flyway pose sa référence à la version 11 puis applique V12+), avec le même
 * secret de jeton local que le serveur Next.js. Construire d'abord : (cd backend && mvn -q package -DskipTests).
 */
export const SPRING_PORT = Number(process.env.E2E_SPRING_PORT ?? 8181);
export const DEV_TOKEN_SECRET = "e2e-dev-token-secret-0123456789-abcdefghij";

export const springEnabled = () => process.env.E2E_SPRING === "1";

/** Modules basculés : tous, sauf E2E_SPRING_MODULES=identité,… */
function springModules(): string[] {
  return (
    process.env.E2E_SPRING_MODULES ??
    "identity,calendar,referential,absence,compliance,timesheet,documents,notification,reporting,gdpr"
  )
    .split(",")
    .map((m) => m.trim())
    .filter(Boolean);
}

/** Drapeaux transmis au serveur Next.js (BACKEND_<MODULE>=spring). */
export function springEnv(): Record<string, string> {
  if (!springEnabled()) return {};
  const modules = springModules();
  return {
    BACKEND_URL: `http://localhost:${SPRING_PORT}`,
    BACKEND_DEV_TOKEN_SECRET: DEV_TOKEN_SECRET,
    ...Object.fromEntries(modules.map((m) => [`BACKEND_${m.toUpperCase()}`, "spring"])),
  };
}

/** Secret de scellement vu par `next dev` : variables du processus, puis fichier .env (lu sans l'afficher). */
function authCodeSecret(): string {
  const env: Record<string, string | undefined> = { ...process.env };
  const file = path.resolve(__dirname, "../.env");
  // Harnais e2e : chemins fixes du dépôt (.env, backend/target), jamais dérivés d'une entrée utilisateur.
  // nosemgrep: fs-outside-storage-module
  if (existsSync(file)) {
    // nosemgrep: fs-outside-storage-module
    for (const line of readFileSync(file, "utf8").split("\n")) {
      const m = /^\s*(AUTH_CODE_SECRET|AUTH_SECRET)\s*=\s*"?([^"\n]*)"?\s*$/.exec(line);
      if (m && env[m[1]] === undefined) env[m[1]] = m[2];
    }
  }
  const secret = (env.AUTH_CODE_SECRET?.trim() || env.AUTH_SECRET?.trim()) ?? "";
  if (secret.length < 32) throw new Error("AUTH_CODE_SECRET ou AUTH_SECRET (32 caractères minimum) requis pour les e2e Spring");
  return secret;
}

let child: ChildProcess | null = null;

export async function startSpring(databaseUrl: string): Promise<void> {
  const dir = path.resolve(__dirname, "../backend/target");
  // nosemgrep: fs-outside-storage-module
  const jar = existsSync(dir) ? readdirSync(dir).find((f) => /^freelance-hub-backend-.*\.jar$/.test(f)) : undefined;
  if (!jar) throw new Error("Jar du backend absent : (cd backend && mvn -q package -DskipTests)");
  const u = new URL(databaseUrl);
  child = spawn(
    "java",
    [
      "-jar",
      path.join(dir, jar),
      "--spring.profiles.active=migrate",
      `--server.port=${SPRING_PORT}`,
      // E-mails journalisés seulement (jamais le SMTP_URL de l'environnement) ; module notification de Spring actif
      // si basculé côté Next.js (un seul expéditeur). Relances non planifiées pendant la suite.
      "--freelancehub.mail.enabled=false",
      `--freelancehub.notification.enabled=${springModules().includes("notification")}`,
    ],
    {
      env: {
        ...process.env,
        DATABASE_URL: `jdbc:postgresql://${u.host}${u.pathname}`,
        DATABASE_USER: decodeURIComponent(u.username),
        DATABASE_PASSWORD: decodeURIComponent(u.password),
        BACKEND_DEV_TOKEN_SECRET: DEV_TOKEN_SECRET,
        // Même secret de scellement que `next dev` (AUTH_CODE_SECRET, sinon AUTH_SECRET de .env en développement) :
        // chaque backend vérifie les codes émis par l'autre (golden test inverse du parcours e2e).
        AUTH_CODE_SECRET: authCodeSecret(),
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
