import { defineConfig, devices } from "@playwright/test";
import { springEnv } from "./e2e/spring";

/**
 * Tests de bout en bout (Lot 6), avec le backend Spring (seul backend, E8b).
 *   (cd backend && mvn -q package -DskipTests)
 *   E2E_DATABASE_URL=postgresql://…/freelancehub_e2e  E2E_BASE_URL=http://localhost:3200  npm run test:e2e
 * - E2E_DATABASE_URL (obligatoire) : base DÉDIÉE (nom en _e2e ou _test), migrée (Flyway, jar du backend) et remplie
 *   (seed) avant la suite ; le backend Spring est démarré sur cette base (e2e/global-setup.ts) ;
 * - E2E_BASE_URL : serveur Next.js déjà démarré, relié à CE backend (BACKEND_URL, BACKEND_DEV_TOKEN_SECRET de
 *   e2e/spring.ts) ; sinon `next dev` est lancé. (Pas `next start` : la connexion de démo est désactivée en production,
 *   volontairement sans exception.)
 * Les tests modifient les données : exécution séquentielle (1 worker).
 */
const baseURL = process.env.E2E_BASE_URL ?? "http://localhost:3300";

export default defineConfig({
  testDir: "./e2e",
  globalSetup: "./e2e/global-setup.ts",
  fullyParallel: false,
  workers: 1,
  // Pas de nouvelle tentative : la suite modifie les données (un second essai échouerait autrement).
  retries: 0,
  reporter: process.env.CI ? [["list"], ["html", { open: "never" }]] : "list",
  // Large : en CI, `next dev` compile chaque route à la première visite.
  timeout: 180_000,
  use: {
    baseURL,
    locale: "fr-FR",
    timezoneId: "Africa/Casablanca",
    trace: "retain-on-failure",
    ...devices["Desktop Chrome"],
    // Chrome installé sur le poste / l'agent CI (pas de téléchargement de navigateur).
    channel: process.env.E2E_BROWSER_CHANNEL ?? "chrome",
  },
  webServer: process.env.E2E_BASE_URL
    ? undefined
    : {
        // Interface locale seulement (E8-SEC-15) : la connexion de démo n'est pas exposée au réseau local.
        command: "npx next dev -p 3300 -H 127.0.0.1",
        // Page sans appel au backend : le serveur est prêt avant que globalSetup ne migre, remplisse la base et démarre
        // le backend Spring.
        url: `${baseURL}/verify`,
        reuseExistingServer: false,
        // Next.js n'a aucun accès à la base : les URL de la base (environnement, fichier .env) lui sont masquées.
        env: { DATABASE_URL: "", E2E_DATABASE_URL: "", AUTH_DEV_LOGIN: "true", ...springEnv() },
        timeout: 120_000,
      },
});
