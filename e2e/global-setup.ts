import { execFileSync } from "node:child_process";
import { migrate, startSpring, stopSpring } from "./spring";

/**
 * Prépare la base de test puis démarre le backend Spring (seul backend) :
 * 1. migrations Flyway par le jar du backend (profil migrate) ;
 * 2. données de démonstration (seed idempotent, node-postgres) ;
 * 3. backend Spring sur la même base, arrêté en fin de suite.
 * Le serveur Next.js ne reçoit aucune URL de base (playwright.config.ts).
 */
export default async function globalSetup() {
  const url = process.env.E2E_DATABASE_URL;
  if (!url) throw new Error("E2E_DATABASE_URL est obligatoire (base dédiée aux tests, réinitialisée à chaque exécution).");
  // Le nom de la base doit se terminer par _e2e ou _test : la suite efface tout avant de s'exécuter.
  const name = new URL(url).pathname.replace(/^\//, "");
  if (!/(_e2e|_test)$/.test(name)) {
    throw new Error(`Refus : la base « ${name} » ne se termine pas par _e2e ou _test. Utilisez une base dédiée aux tests.`);
  }
  migrate(url);
  execFileSync("npx", ["tsx", "scripts/seed.ts"], { stdio: "inherit", env: { ...process.env, DATABASE_URL: url } });
  await startSpring(url);
  return () => stopSpring();
}
