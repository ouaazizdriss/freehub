import { expect, type Page } from "@playwright/test";
import pg from "pg";

/**
 * Toutes les connexions de la suite viennent de la même adresse : la limite « login » (20 / 5 min)
 * serait atteinte. On remet à zéro ses compteurs avant chaque connexion (base de test uniquement).
 */
async function resetLoginRateLimit() {
  const client = new pg.Client({ connectionString: process.env.E2E_DATABASE_URL });
  await client.connect();
  try {
    await client.query(`DELETE FROM "RateLimit" WHERE key LIKE 'login:%'`);
  } finally {
    await client.end();
  }
}

/** Connexion de démonstration (dev / test uniquement) en cliquant sur le compte. */
export async function login(page: Page, name: string) {
  await resetLoginRateLimit();
  await page.context().clearCookies();
  await page.goto("/login");
  await page.getByRole("button", { name: new RegExp(name) }).click();
  await page.waitForURL((url) => !url.pathname.startsWith("/login"));
}

export async function expectSaved(page: Page) {
  await expect(page.getByText(/Brouillon enregistré à/)).toBeVisible({ timeout: 10_000 });
}
