/**
 * Exécuté par e2e/security.spec.ts via tsx (le client Prisma généré ne se charge pas dans le
 * chargeur de Playwright). Tente de modifier un CRA validé par Prisma ; affiche un JSON des erreurs.
 *   DATABASE_URL=… npx tsx e2e/support/prisma-lock-check.ts <timesheetId>
 */
import { PrismaPg } from "@prisma/adapter-pg";
import { PrismaClient } from "../../src/generated/prisma/client";

const id = process.argv[2];
const prisma = new PrismaClient({ adapter: new PrismaPg({ connectionString: process.env.DATABASE_URL! }) });

async function attempt(fn: () => Promise<unknown>): Promise<string> {
  try {
    await fn();
    return "ACCEPTED";
  } catch (e) {
    return e instanceof Error ? e.message : String(e);
  }
}

async function main() {
  const result = {
    update: await attempt(() => prisma.timesheet.update({ where: { id }, data: { totalAmountCents: 1 } })),
    delete: await attempt(() => prisma.timesheet.delete({ where: { id } })),
    days: await attempt(() => prisma.timesheetDay.updateMany({ where: { timesheetId: id }, data: { overtimeHours: 9 } })),
  };
  console.log(JSON.stringify(result));
}

main().finally(() => prisma.$disconnect());
