import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { expect, test, type APIRequestContext } from "@playwright/test";
import pg from "pg";
import { login } from "./helpers";
import { AUTH_CODE_SECRET, backendJar, jdbcEnv, SPRING_PORT } from "./spring";

/**
 * Tests de sécurité (audit phase 3) : contrôle d'accès objet (IDOR), verrous des CRA figés, relances, rôles de la
 * base, purge. Les identifiants des objets d'autrui sont lus directement en base (données du seed).
 */

let client: pg.Client;

test.beforeAll(async () => {
  client = new pg.Client({ connectionString: process.env.E2E_DATABASE_URL });
  await client.connect();
});
test.afterAll(async () => {
  await client.end();
});

/** Rôles de production (backend/db/roles.sql, idempotent), avec des mots de passe locaux jetables (base de test). */
const ROLE_PASSWORD = (role: string) => `${role}-e2e-local`;
async function prepareRoles() {
  // Fichier fixe du dépôt, jamais dérivé d'une entrée.
  // nosemgrep: fs-outside-storage-module
  await client.query(readFileSync("backend/db/roles.sql", "utf8"));
  for (const role of ["fh_app", "fh_retention"]) await client.query(`ALTER ROLE ${role} PASSWORD '${ROLE_PASSWORD(role)}'`);
}

async function one<T extends Record<string, unknown>>(sql: string, params: unknown[] = []): Promise<T> {
  const { rows } = await client.query(sql, params);
  if (!rows[0]) throw new Error(`Aucune ligne : ${sql}`);
  return rows[0] as T;
}

/** CRA (le plus récent, statut donné) d'un freelance désigné par son nom. */
function timesheetOf(name: string, status: string) {
  return one<{ id: string; freelancerId: string }>(
    `SELECT t.id, t."freelancerId" FROM "Timesheet" t
       JOIN "Freelancer" f ON f.id = t."freelancerId" JOIN "User" u ON u.id = f."userId"
      WHERE u.name = $1 AND t.status = $2 ORDER BY t.month DESC LIMIT 1`,
    [name, status],
  );
}

async function status(request: APIRequestContext, path: string) {
  return (await request.get(path, { maxRedirects: 0 })).status();
}

test.describe("IDOR : un utilisateur ne peut pas lire les objets d'un autre", () => {
  test("freelance A ne télécharge ni le CRA, ni la pièce, ni l'export RGPD de B", async ({ page }) => {
    const other = await timesheetOf("Sofia Amrani", "VALIDATED");
    const own = await timesheetOf("Camille Rey", "VALIDATED");
    const doc = await one<{ id: string }>(`SELECT d.id FROM "FreelancerDocument" d WHERE d."freelancerId" = $1 LIMIT 1`, [
      (await timesheetOf("Karim Benali", "VALIDATED")).freelancerId,
    ]);

    await login(page, "Camille Rey");
    // Témoin : son propre CRA est accessible
    expect(await status(page.request, `/api/cra/${own.id}/pdf`)).toBe(200);
    // CRA d'autrui : introuvable (le périmètre est dans la requête, pas de fuite d'existence)
    expect(await status(page.request, `/api/cra/${other.id}/pdf`)).toBe(404);
    expect(await status(page.request, `/api/cra/${other.id}/xlsx`)).toBe(404);
    // Pièce justificative d'autrui
    expect(await status(page.request, `/api/documents/${doc.id}`)).toBe(404);

    // Export RGPD : le paramètre ?freelance= est ignoré pour un freelance (toujours ses propres données)
    const res = await page.request.get(`/api/rgpd/export?freelance=${other.freelancerId}`);
    expect(res.status()).toBe(200);
    const body = await res.text();
    expect(body).toContain("Camille Rey");
    expect(body).not.toContain("Sofia Amrani");
    expect(body).not.toContain(other.freelancerId);
  });

  test("manager hors périmètre : CRA d'une autre mission introuvable, export mensuel refusé aux freelances", async ({ page }) => {
    const outOfScope = await timesheetOf("Camille Rey", "VALIDATED"); // mission de Mehdi Tazi
    const inScope = await timesheetOf("Sofia Amrani", "VALIDATED"); // mission de Salma Berrada
    await login(page, "Salma Berrada");
    expect(await status(page.request, `/api/cra/${inScope.id}/pdf`)).toBe(200);
    expect(await status(page.request, `/api/cra/${outOfScope.id}/pdf`)).toBe(404);
    expect(await status(page.request, `/api/rgpd/export?freelance=${outOfScope.freelancerId}`)).toBe(403);

    await login(page, "Camille Rey");
    expect(await status(page.request, "/api/exports/monthly?month=2026-09")).toBe(403);
  });

  test("brouillon d'un freelance : invisible pour son manager", async ({ page }) => {
    // Un brouillon quelconque (les autres suites en soumettent certains) et le manager de sa mission
    const draft = await one<{ id: string; manager: string }>(
      `SELECT t.id, m.name AS manager FROM "Timesheet" t
         JOIN "PurchaseOrder" po ON po.id = t."purchaseOrderId" JOIN "Mission" mi ON mi.id = po."missionId"
         JOIN "User" m ON m.id = mi."managerId"
        WHERE t.status = 'DRAFT' LIMIT 1`,
    );
    await login(page, draft.manager);
    expect(await status(page.request, `/api/cra/${draft.id}/pdf`)).toBe(404);
  });

  test("téléchargement déclenché depuis un autre site : refusé", async ({ page }) => {
    const own = await timesheetOf("Camille Rey", "VALIDATED");
    await login(page, "Camille Rey");
    const res = await page.request.get(`/api/cra/${own.id}/pdf`, { headers: { "sec-fetch-site": "cross-site" } });
    expect(res.status()).toBe(403);
  });
});

test.describe("Intégrité : CRA soumis et validés verrouillés en base", () => {
  test("SQL brut : modification et suppression d'un CRA validé refusées", async () => {
    const validated = await timesheetOf("Sofia Amrani", "VALIDATED");
    await expect(client.query(`UPDATE "Timesheet" SET "totalAmountCents" = 1 WHERE id = $1`, [validated.id])).rejects.toThrow(
      /modification interdite/,
    );
    await expect(client.query(`DELETE FROM "Timesheet" WHERE id = $1`, [validated.id])).rejects.toThrow(/suppression interdite/);
    await expect(
      client.query(`UPDATE "TimesheetDay" SET "overtimeHours" = 9 WHERE "timesheetId" = $1`, [validated.id]),
    ).rejects.toThrow(/verrouillés/);
    await expect(client.query(`DELETE FROM "TimesheetDay" WHERE "timesheetId" = $1`, [validated.id])).rejects.toThrow(
      /verrouillés/,
    );
  });

  test("SQL brut : CRA soumis — saisie figée, seule la décision est possible", async () => {
    const submitted = await timesheetOf("Léa Fontaine", "SUBMITTED");
    await expect(client.query(`UPDATE "Timesheet" SET "totalWorkHalfDays" = 0 WHERE id = $1`, [submitted.id])).rejects.toThrow(
      /modification interdite/,
    );
    await expect(client.query(`UPDATE "Timesheet" SET status = 'DRAFT' WHERE id = $1`, [submitted.id])).rejects.toThrow(
      /transition vers DRAFT interdite/,
    );
    await expect(
      client.query(
        `INSERT INTO "TimesheetDay" (id, "timesheetId", date, "workHalfDays", "absenceHalfDays", "overtimeHours", "onCall")
         VALUES ('sec-test-day', $1, '2026-10-31', 2, 0, 0, false)`,
        [submitted.id],
      ),
    ).rejects.toThrow(/verrouillés/);
  });

  test("client applicatif (requêtes préparées, transaction) : modification d'un CRA validé refusée", async () => {
    const validated = await timesheetOf("Sofia Amrani", "VALIDATED");
    // Client node-postgres indépendant, chargé par tsx dans un processus séparé (e2e/support/lock-check.ts)
    const out = execFileSync("npx", ["tsx", "e2e/support/lock-check.ts", validated.id], {
      env: { ...process.env, DATABASE_URL: process.env.E2E_DATABASE_URL },
      encoding: "utf8",
    });
    const result = JSON.parse(out.trim().split("\n").at(-1)!) as Record<"update" | "delete" | "days", string>;
    expect(result.update).toMatch(/modification interdite/);
    expect(result.delete).toMatch(/suppression interdite/);
    expect(result.days).toMatch(/verrouillés/);
  });
});

test.describe("Relances : aucun déclencheur HTTP (tâche planifiée du backend Spring)", () => {
  test("l'ancienne route cron n'existe plus, avec ou sans secret ; le backend n'en expose pas d'anonyme", async ({ request }) => {
    expect((await request.post("/api/cron/reminders")).status()).toBe(404);
    const bearer = "Bearer " + "x".repeat(40);
    expect((await request.post("/api/cron/reminders", { headers: { authorization: bearer } })).status()).toBe(404);
    expect((await request.get("/api/cron/reminders")).status()).toBe(404);
    // Côté Spring, toute l'API exige un jeton : pas de déclencheur anonyme ni à secret partagé.
    const spring = `http://localhost:${SPRING_PORT}`;
    expect((await request.post(`${spring}/api/cron/reminders`)).status()).toBe(401);
    expect((await request.post(`${spring}/api/cron/reminders`, { headers: { authorization: bearer } })).status()).toBe(401);
  });
});

test.describe("Sessions", () => {
  test("SEC-08 : la déconnexion par l'endpoint Auth.js révoque aussi les copies du jeton", async ({ page, browser }) => {
    await login(page, "Camille Rey");
    const copied = await page.context().storageState();
    // Témoin : la copie du jeton donne accès avant la déconnexion
    const before = await browser.newContext({ storageState: copied });
    expect(await status(before.request, "/api/rgpd/export")).toBe(200);
    await before.close();

    const { csrfToken } = (await (await page.request.get("/api/auth/csrf")).json()) as { csrfToken: string };
    const out = await page.request.post("/api/auth/signout", { form: { csrfToken }, maxRedirects: 0 });
    expect(out.status()).toBe(302);

    const replay = await browser.newContext({ storageState: copied });
    expect(await status(replay.request, "/api/rgpd/export")).not.toBe(200);
    await replay.close();
  });
});

test.describe("SEC-02 : rôle applicatif sans privilège ; échappatoire des triggers réservée à la purge", () => {
  // Rôles de test créés sur le serveur LOCAL de la base e2e (mots de passe locaux, jetables).
  const roleUrl = (role: string) => {
    const url = new URL(process.env.E2E_DATABASE_URL!);
    url.username = role;
    url.password = ROLE_PASSWORD(role);
    return url.toString();
  };

  test.beforeAll(prepareRoles);

  async function as<T>(role: string, fn: (c: pg.Client) => Promise<T>): Promise<T> {
    const c = new pg.Client({ connectionString: roleUrl(role) });
    await c.connect();
    try {
      return await fn(c);
    } finally {
      await c.end();
    }
  }

  test("fh_app : DML seulement, ni désactivation de trigger, ni TRUNCATE, ni superutilisateur", async () => {
    const validated = await timesheetOf("Sofia Amrani", "VALIDATED");
    await as("fh_app", async (c) => {
      const { rows } = await c.query("SELECT rolsuper FROM pg_roles WHERE rolname = current_user");
      expect(rows[0].rolsuper).toBe(false);
      expect((await c.query(`SELECT count(*)::int AS n FROM "Timesheet"`)).rows[0].n).toBeGreaterThan(0);
      await expect(c.query(`ALTER TABLE "Timesheet" DISABLE TRIGGER ALL`)).rejects.toThrow(/owner|propriétaire/i);
      await expect(c.query(`TRUNCATE "AuditLog"`)).rejects.toThrow(/permission|droit/i);
      await expect(c.query(`SET session_replication_role = replica`)).rejects.toThrow(/permission|droit/i);
      await expect(c.query(`UPDATE "Timesheet" SET "totalAmountCents" = 1 WHERE id = $1`, [validated.id])).rejects.toThrow(
        // Message selon l'état du scellement : verrou du CRA validé, ou code d'authenticité exigé
        /modification interdite|validé : code d'authenticité obligatoire/,
      );
    });
  });

  test("fh_app : activer app.retention_purge ne lève pas les verrous", async () => {
    const validated = await timesheetOf("Sofia Amrani", "VALIDATED");
    await as("fh_app", async (c) => {
      await c.query("BEGIN");
      await c.query(`SELECT set_config('app.retention_purge', 'on', true)`);
      await expect(c.query(`UPDATE "Timesheet" SET "totalAmountCents" = 1 WHERE id = $1`, [validated.id])).rejects.toThrow(
        // Message selon l'état du scellement : verrou du CRA validé, ou code d'authenticité exigé
        /modification interdite|validé : code d'authenticité obligatoire/,
      );
      await c.query("ROLLBACK");
    });
  });

  test('fh_app : masquer pg_roles ou "Timesheet" par une vue temporaire ne lève pas les verrous', async () => {
    const validated = await timesheetOf("Sofia Amrani", "VALIDATED");
    await as("fh_app", async (c) => {
      // Vue temporaire pg_roles qui prétend que l'utilisateur est superutilisateur
      await c.query("BEGIN");
      await c.query(`SELECT set_config('app.retention_purge', 'on', true)`).catch(() => {});
      const shadowed = await c
        .query(`CREATE TEMP VIEW pg_roles AS SELECT current_user::name AS rolname, true AS rolsuper`)
        .then(() => true)
        .catch(() => false); // TEMP révoqué : la tentative échoue d'emblée, c'est le résultat attendu
      if (shadowed) {
        await expect(c.query(`DELETE FROM "TimesheetDay" WHERE "timesheetId" = $1`, [validated.id])).rejects.toThrow(
          /verrouillés/,
        );
      }
      await c.query("ROLLBACK");

      // Vue temporaire "Timesheet" qui fait passer le CRA parent pour un brouillon
      await c.query("BEGIN");
      const shadowedTs = await c
        .query(`CREATE TEMP VIEW "Timesheet" AS SELECT id, 'DRAFT'::"TimesheetStatus" AS status FROM public."Timesheet"`)
        .then(() => true)
        .catch(() => false);
      if (shadowedTs) {
        await expect(
          c.query(`UPDATE public."TimesheetDay" SET "overtimeHours" = 9 WHERE "timesheetId" = $1`, [validated.id]),
        ).rejects.toThrow(/verrouillés/);
      }
      await c.query("ROLLBACK");
    });
  });

  test("E8-SEC-04 : journal d'audit en ajout seul pour fh_app, purge réservée à fh_retention", async () => {
    // Une ligne du journal, écrite par le propriétaire (connexion de la suite) comme le ferait l'application.
    await client.query(
      `INSERT INTO "AuditLog" (id, entity, "entityId", action, payload)
       VALUES ('e8-sec-04', 'Security', 'anonyme', 'LOGIN_DENIED', '{"ip":"203.0.113.4"}') ON CONFLICT (id) DO NOTHING`,
    );
    await as("fh_app", async (c) => {
      // Ce que fait l'application : ajout et lecture.
      await c.query("BEGIN");
      await c.query(
        `INSERT INTO "AuditLog" (id, entity, "entityId", action) VALUES ('e8-sec-04-app', 'Security', 'anonyme', 'LOGIN')`,
      );
      expect((await c.query(`SELECT count(*)::int AS n FROM "AuditLog" WHERE id = 'e8-sec-04'`)).rows[0].n).toBe(1);
      await c.query("ROLLBACK");
      // Effacer ou réécrire des traces : refusé par les droits.
      await expect(c.query(`UPDATE "AuditLog" SET payload = NULL WHERE id = 'e8-sec-04'`)).rejects.toThrow(/permission|droit/i);
      await expect(c.query(`DELETE FROM "AuditLog" WHERE id = 'e8-sec-04'`)).rejects.toThrow(/permission|droit/i);
    });
    // Propriétaire du schéma : le trigger refuse hors de la transaction de la purge.
    await expect(client.query(`UPDATE "AuditLog" SET payload = NULL WHERE id = 'e8-sec-04'`)).rejects.toThrow(
      /Journal d'audit : modification interdite/,
    );
    await expect(client.query(`DELETE FROM "AuditLog" WHERE id = 'e8-sec-04'`)).rejects.toThrow(
      /Journal d'audit : suppression interdite/,
    );
    // fh_retention : anonymisation (payload) et suppression, seulement dans la transaction de la purge (annulée ici).
    await as("fh_retention", async (c) => {
      await expect(c.query(`DELETE FROM "AuditLog" WHERE id = 'e8-sec-04'`)).rejects.toThrow(
        /Journal d'audit : suppression interdite/,
      );
      await c.query("BEGIN");
      await c.query(`SELECT set_config('app.retention_purge', 'on', true)`);
      expect((await c.query(`UPDATE "AuditLog" SET payload = NULL WHERE id = 'e8-sec-04'`)).rowCount).toBe(1);
      expect((await c.query(`DELETE FROM "AuditLog" WHERE id = 'e8-sec-04'`)).rowCount).toBe(1);
      await c.query("ROLLBACK");
    });
    expect((await client.query(`SELECT payload->>'ip' AS ip FROM "AuditLog" WHERE id = 'e8-sec-04'`)).rows[0].ip).toBe(
      "203.0.113.4",
    );
  });

  test("fh_retention : la purge reste possible (dans une transaction annulée)", async () => {
    const validated = await timesheetOf("Sofia Amrani", "VALIDATED");
    await as("fh_retention", async (c) => {
      await c.query("BEGIN");
      await c.query(`SELECT set_config('app.retention_purge', 'on', true)`);
      await c.query(`DELETE FROM "TimesheetDay" WHERE "timesheetId" = $1`, [validated.id]);
      const res = await c.query(`DELETE FROM "Timesheet" WHERE id = $1`, [validated.id]);
      expect(res.rowCount).toBe(1);
      await c.query("ROLLBACK");
    });
  });
});

test.describe("SEC-12 : RGPD — export d'accès complet, rétention des journaux de sécurité", () => {
  test("l'export inclut les décisions prises par d'autres sur ses CRA, et les détails des événements", async ({ page }) => {
    const own = await timesheetOf("Camille Rey", "VALIDATED");
    const manager = await one<{ id: string }>(`SELECT id FROM "User" WHERE name = 'Mehdi Tazi'`);
    const camille = await one<{ id: string }>(`SELECT id FROM "User" WHERE name = 'Camille Rey'`);
    await client.query(
      `INSERT INTO "AuditLog" (id, "actorId", entity, "entityId", action, payload)
       VALUES ('sec12-decision', $1, 'Timesheet', $2, 'REJECT', '{"reason":"motif-sec12"}'),
              ('sec12-security', $3, 'Security', $3, 'LOGIN', '{"ip":"203.0.113.12"}')
       ON CONFLICT (id) DO NOTHING`,
      [manager.id, own.id, camille.id],
    );
    await login(page, "Camille Rey");
    const body = await (await page.request.get("/api/rgpd/export")).text();
    expect(body).toContain("motif-sec12");
    expect(body).toContain("203.0.113.12");
  });

  test("la purge (simulation, commande du backend) retient les événements de sécurité de plus de 12 mois", async () => {
    await prepareRoles();
    await client.query(
      `INSERT INTO "AuditLog" (id, entity, "entityId", action, payload, "createdAt")
       VALUES ('sec12-old-security', 'Security', 'anonyme', 'LOGIN_DENIED', '{"ip":"198.51.100.1"}', now() - interval '13 months')
       ON CONFLICT (id) DO NOTHING`,
    );
    // Commande d'exploitation du jar (profil retention, ADR-0031), connectée en fh_retention.
    // Simulation uniquement : jamais --apply dans les tests (l'application est couverte par GdprIT, Testcontainers).
    const env: NodeJS.ProcessEnv = {
      ...process.env,
      DATABASE_URL: jdbcEnv(process.env.E2E_DATABASE_URL!).DATABASE_URL,
      RETENTION_DATABASE_USER: "fh_retention",
      RETENTION_DATABASE_PASSWORD: ROLE_PASSWORD("fh_retention"),
      AUTH_CODE_SECRET,
    };
    delete env.DATABASE_USER;
    delete env.DATABASE_PASSWORD;
    const out = execFileSync("java", ["-jar", backendJar(), "--spring.profiles.active=retention", "--logging.level.root=WARN"], {
      env,
      encoding: "utf8",
    });
    expect(out).toMatch(/Événements de sécurité de plus de 12 mois\D+[1-9]/);
    expect(out).toContain("Simulation : rien n'a été modifié");
    expect((await client.query(`SELECT 1 FROM "AuditLog" WHERE id = 'sec12-old-security'`)).rowCount).toBe(1);
  });
});

test.describe("SEC-04 : CSP à nonce, sans 'unsafe-inline' pour les scripts", () => {
  function scriptSrc(csp: string | undefined) {
    return (
      (csp ?? "")
        .split(";")
        .map((d) => d.trim())
        .find((d) => d.startsWith("script-src")) ?? ""
    );
  }

  test("en-tête CSP : nonce unique par réponse, pas de 'unsafe-inline'", async ({ request }) => {
    const nonces = new Set<string>();
    for (const path of ["/login", "/verify", "/login"]) {
      const res = await request.get(path, { maxRedirects: 0 });
      const directive = scriptSrc(res.headers()["content-security-policy"]);
      expect(directive, path).not.toContain("'unsafe-inline'");
      const nonce = directive.match(/'nonce-([A-Za-z0-9+/=]+)'/)?.[1];
      expect(nonce, `${path} : ${directive}`).toBeTruthy();
      nonces.add(nonce!);
    }
    expect(nonces.size).toBe(3);
  });

  test("les pages s'affichent et s'hydratent sans violation de CSP", async ({ page }) => {
    const violations: string[] = [];
    page.on("console", (msg) => {
      if (/Content Security Policy|Refused to (execute|load|apply)/i.test(msg.text())) violations.push(msg.text());
    });
    await page.goto("/verify");
    await page.getByRole("textbox").first().fill("CRA-0000-0000-AAAAAAAAAA");
    await login(page, "Camille Rey");
    for (const path of ["/", "/cra", "/missions", "/absences"]) {
      await page.goto(path);
      await page.waitForLoadState("networkidle");
    }
    expect(violations).toEqual([]);
  });
});

test("SEC-04 : les 404 de chemins de fichiers (robots.txt…) portent aussi la CSP", async ({ request }) => {
  for (const path of ["/robots.txt", "/sitemap.xml", "/inexistant.json"]) {
    const res = await request.get(path, { maxRedirects: 0 });
    expect(res.status(), path).not.toBe(307);
    expect(res.headers()["content-security-policy"], path).toMatch(/default-src/);
  }
});
