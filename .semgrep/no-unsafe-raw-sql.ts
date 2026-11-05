import { Prisma } from "@/generated/prisma/client";
import { db } from "@/lib/db";

export async function examples(tx: Prisma.TransactionClient, id: string, table: string) {
  // ok: no-unsafe-raw-sql
  await tx.$queryRaw`SELECT id FROM "Timesheet" WHERE id = ${id} FOR UPDATE`;
  // ok: no-unsafe-raw-sql
  await tx.$executeRaw`SELECT pg_advisory_xact_lock(hashtext(${`absence:${id}`}))`;
  // ok: no-unsafe-raw-sql
  await db.$queryRaw(Prisma.sql`SELECT 1 WHERE ${id} IS NOT NULL`);

  // ruleid: no-unsafe-raw-sql
  await db.$queryRawUnsafe(`SELECT * FROM "User" WHERE id = '${id}'`);
  // ruleid: no-unsafe-raw-sql
  await db.$executeRawUnsafe("TRUNCATE " + table);
  // ruleid: no-unsafe-raw-sql
  await tx.$queryRaw(Prisma.raw(`SELECT * FROM ${table}`));
  // ruleid: no-unsafe-raw-sql
  await tx.$executeRaw("DELETE FROM \"User\" WHERE id = '" + id + "'" as unknown as TemplateStringsArray);
}
