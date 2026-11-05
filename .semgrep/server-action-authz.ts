"use server";

import { requireRole, requireUser } from "@/lib/auth/dal";
import { db } from "@/lib/db";

// ok: server-action-missing-authz
export async function saveDraft(input: unknown) {
  const user = await requireRole(["FREELANCE"]);
  return db.timesheet.findFirst({ where: { freelancer: { userId: user.id } } });
}

// ok: server-action-missing-authz
export async function whoAmI() {
  const user = await requireUser();
  return user.name;
}

// ruleid: server-action-missing-authz
export async function deleteEverything(id: string) {
  return db.timesheet.delete({ where: { id } });
}

// ruleid: server-action-missing-authz
export const sneaky = async (id: string) => {
  return db.user.findUnique({ where: { id } });
};

// ok: server-action-missing-authz
export const guarded = async (id: string) => {
  const user = await requireRole(["ADMIN"]);
  return db.user.findUnique({ where: { id, NOT: { id: user.id } } });
};

// ok: server-action-missing-authz
export async function lateCheck(id: string) {
  // ruleid: server-action-db-before-authz
  const row = await db.timesheet.findUnique({ where: { id } });
  const user = await requireRole(["MANAGER"]);
  // ok: server-action-db-before-authz
  await db.auditLog.create({ data: { actorId: user.id, entity: "Timesheet", entityId: row?.id ?? id, action: "READ" } });
}

// Fonction interne non exportée : n'est pas une action
// ok: server-action-missing-authz
async function helper(id: string) {
  return db.timesheet.findUnique({ where: { id } });
}

export function Page() {
  // ruleid: server-action-missing-authz
  async function inlineAction(data: FormData) {
    "use server";
    await db.user.update({ where: { id: String(data.get("id")) }, data: { active: false } });
  }
  // ok: server-action-missing-authz
  async function inlineGuarded(data: FormData) {
    "use server";
    await requireRole(["ADMIN"]);
    await db.user.update({ where: { id: String(data.get("id")) }, data: { active: false } });
  }
  return [inlineAction, inlineGuarded, helper];
}
