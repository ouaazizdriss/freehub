/**
 * Exécuté par e2e/security.spec.ts via tsx, dans un processus séparé : client node-postgres indépendant de celui du
 * test, qui écrit comme le fait l'application (requêtes préparées, paramètres liés, transaction, "updatedAt" posé).
 * Tente de modifier un CRA validé, de le supprimer et de modifier ses jours ; affiche un JSON des erreurs.
 *   DATABASE_URL=… npx tsx e2e/support/lock-check.ts <timesheetId>
 */
import pg from "pg";

const id = process.argv[2];

async function attempt(db: pg.Client, name: string, text: string, values: unknown[]): Promise<string> {
  // Chaque tentative dans sa propre transaction, annulée si elle venait à aboutir : la base de test reste intacte.
  await db.query("BEGIN");
  try {
    await db.query({ name, text, values });
    return "ACCEPTED";
  } catch (e) {
    return e instanceof Error ? e.message : String(e);
  } finally {
    await db.query("ROLLBACK");
  }
}

async function main() {
  if (!id) throw new Error("Identifiant du CRA attendu en argument");
  const db = new pg.Client({ connectionString: process.env.DATABASE_URL, options: "-c TimeZone=UTC" });
  await db.connect();
  try {
    const result = {
      update: await attempt(
        db,
        "lock-update",
        `UPDATE "Timesheet" SET "totalAmountCents" = $2, "updatedAt" = now() WHERE id = $1 RETURNING id`,
        [id, 1],
      ),
      delete: await attempt(db, "lock-delete", `DELETE FROM "Timesheet" WHERE id = $1 RETURNING id`, [id]),
      days: await attempt(db, "lock-days", `UPDATE "TimesheetDay" SET "overtimeHours" = $2 WHERE "timesheetId" = $1`, [id, 9]),
    };
    console.log(JSON.stringify(result));
  } finally {
    await db.end();
  }
}

main().catch((e) => {
  console.error(e instanceof Error ? e.message : e);
  process.exit(1);
});
