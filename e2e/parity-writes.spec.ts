import { expect, test, type Page } from "@playwright/test";
import { login } from "./helpers";

/**
 * Parité des écritures E2/E3 (plan 2.6, § 5.1) : référentiel (mission, BC, freelance, contrat, désactivation,
 * réactivation), pièce justificative, absence (déclaration puis annulation) et signature. Le même spec passe avec
 * l'implémentation Next.js + Prisma et avec les modules basculés vers Spring (E2E_SPRING=1).
 */
const run = Date.now().toString(36);
const iso = (d: Date) => d.toISOString().slice(0, 10);
const inDays = (n: number) => iso(new Date(Date.now() + n * 86_400_000));

// PDF minimal (en-tête %PDF- vérifié sur le contenu) et PNG 4×4 noir.
const PDF = Buffer.from("%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n");
const PNG = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAADElEQVR4nGNgIB0AAAA0AAF2Xq7DAAAAAElFTkSuQmCC",
  "base64",
);

function form(page: Page, submit: string) {
  return page.locator("form", { has: page.getByRole("button", { name: submit }) });
}

test("référentiel : mission, BC, freelance, contrat, pièce, désactivation et réactivation", async ({ page }) => {
  const mission = `Mission parité ${run}`;
  await login(page, "Inès Lahlou");

  await page.goto("/freelances?vue=missions");
  const newMission = page.locator("details", { hasText: "Nouvelle mission" });
  await newMission.locator("summary").click();
  await newMission.getByLabel("Nom de la mission").fill(mission);
  await newMission.getByLabel("Manager responsable").selectOption({ label: "Mehdi Tazi" });
  await newMission.getByLabel("Début").fill(inDays(-60));
  await newMission.getByLabel("Fin").fill(inDays(300));
  await newMission.getByRole("button", { name: "Créer la mission" }).click();
  await expect(page.getByText("Mission créée.")).toBeVisible();

  const card = page.getByRole("region", { name: mission });
  await card.getByText("Nouveau bon de commande").click();
  await card.getByLabel("Numéro").fill(`PO-${run}`.toUpperCase());
  await card.getByLabel("Budget (jours)").fill("40");
  await card.getByLabel("Début").fill(inDays(-60));
  await card.getByLabel("Fin").fill(inDays(300));
  await card.getByRole("button", { name: "Créer le bon de commande" }).click();
  await expect(page.getByText("Bon de commande créé.")).toBeVisible();

  await page.goto("/freelances/nouveau");
  await page.getByLabel("Nom complet").fill(`Parité ${run}`);
  await page.getByLabel("E-mail (connexion SSO)").fill(`parite-${run}@demo.freelancehub.local`);
  await page.getByLabel("Intitulé du poste").fill("Testeuse");
  await page.getByRole("button", { name: "Créer le freelance" }).click();
  await page.waitForURL(/\/freelances\/[^/]+$/);

  await page.getByText("Nouveau contrat").click();
  const contract = form(page, "Créer le contrat");
  const missionSelect = contract.getByLabel("Mission");
  const option = await missionSelect.locator("option", { hasText: mission }).getAttribute("value");
  await missionSelect.selectOption(option!);
  await contract.getByLabel("Début").fill(inDays(-30));
  await contract.getByLabel("Fin").fill(inDays(200));
  await contract.getByLabel("TJM (HT)").fill("600");
  await contract.getByRole("button", { name: "Créer le contrat" }).click();
  await expect(page.getByText("Contrat créé.")).toBeVisible();

  await page.locator("summary", { hasText: "Déposer une pièce" }).click();
  const doc = form(page, "Déposer la pièce");
  await doc.getByLabel("Type de pièce").selectOption("URSSAF");
  await doc.getByLabel("Date d'expiration").fill(inDays(120));
  await doc.getByLabel("Fichier").setInputFiles({ name: "urssaf.pdf", mimeType: "application/pdf", buffer: PDF });
  await doc.getByRole("button", { name: "Déposer la pièce" }).click();
  await expect(page.getByText("Pièce enregistrée.")).toBeVisible();

  await page.getByRole("button", { name: "Désactiver le compte" }).click();
  await expect(page.getByText("Compte désactivé.")).toBeVisible();
  await page.getByRole("button", { name: "Réactiver le compte" }).click();
  await expect(page.getByText("Compte réactivé.")).toBeVisible();
});

test("freelance : déclaration puis annulation d'une absence, dépôt de signature", async ({ page }) => {
  await login(page, "Léa Fontaine");
  await page.goto("/absences");
  const declare = form(page, "Déclarer l'absence");
  await declare.getByLabel("Du").fill(inDays(70));
  await declare.getByLabel("Au (inclus)").fill(inDays(71));
  await declare.getByLabel("Commentaire").fill(`Parité ${run}`);
  await declare.getByRole("button", { name: "Déclarer l'absence" }).click();
  await expect(page.getByText(/^Absence déclarée/)).toBeVisible();

  // La ligne (et son message) disparaît une fois l'absence annulée.
  const [y, m, d] = inDays(70).split("-");
  const cancel = page.getByRole("button", { name: `Annuler l'absence du ${d}/${m}/${y}` });
  await expect(cancel).toBeVisible();
  await cancel.click();
  await expect(cancel).toHaveCount(0);

  await page.goto("/cra");
  // Le dépôt part de l'onChange React : attendre l'hydratation (page plus lente quand Next.js appelle Spring).
  await page.waitForLoadState("networkidle");
  await page.locator("input[type=file][accept='image/png,image/jpeg']").setInputFiles({
    name: "signature.png",
    mimeType: "image/png",
    buffer: PNG,
  });
  await expect(page.getByText("Signature enregistrée.")).toBeVisible();
});
