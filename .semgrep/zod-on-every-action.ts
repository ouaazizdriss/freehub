"use server";

import { z } from "zod";
import { requireRole } from "@/lib/auth/dal";
import { db } from "@/lib/db";

const schema = z.object({ id: z.string().min(1) });

// ok: server-action-input-not-validated
export async function validated(input: unknown) {
  await requireRole(["ADMIN"]);
  const parsed = schema.safeParse(input);
  if (!parsed.success) return { ok: false };
  return db.user.findUnique({ where: { id: parsed.data.id } });
}

// ok: server-action-input-not-validated
export async function validatedForm(_prev: unknown, data: FormData) {
  await requireRole(["ADMIN"]);
  const { id } = schema.parse(Object.fromEntries(data));
  return db.user.findUnique({ where: { id } });
}

// ok: server-action-input-not-validated
export async function noInput() {
  await requireRole(["ADMIN"]);
  return db.user.count();
}

// ruleid: server-action-input-not-validated
export async function trustsTheClient(input: { id: string }) {
  await requireRole(["ADMIN"]);
  return db.user.findUnique({ where: { id: input.id } });
}

// ruleid: server-action-input-not-validated
export const arrow = async (data: FormData) => {
  await requireRole(["ADMIN"]);
  return db.user.findUnique({ where: { id: String(data.get("id")) } });
};

export function Page() {
  // ruleid: server-action-input-not-validated
  async function inline(data: FormData) {
    "use server";
    await requireRole(["ADMIN"]);
    await db.user.delete({ where: { id: String(data.get("id")) } });
  }
  return inline;
}
