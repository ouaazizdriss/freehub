import "server-only";
import type { CurrentUser } from "@/lib/auth/dal";
import { db } from "@/lib/db";
import { timesheetScope } from "./validation";
import type { TimesheetStatus } from "@/generated/prisma/client";
import { backend } from "@/lib/backend/client";
import { usesSpring } from "@/lib/backend/modules";

type SpringRow = {
  id: string;
  purchaseOrderId: string;
  month: string;
  status: TimesheetStatus;
  submittedAt: string | null;
  totalWorkHalfDays: number;
  totalOvertimeHours: number;
  totalOnCall: number;
  totalAmountCents: number;
  freelancerName: string;
  poNumber: string;
  missionName: string;
};

/** Ligne de la réponse Spring → même forme que la sélection Prisma. */
export function fromSpringRow(r: SpringRow) {
  return {
    id: r.id,
    purchaseOrderId: r.purchaseOrderId,
    month: new Date(`${r.month}T00:00:00Z`),
    status: r.status,
    submittedAt: r.submittedAt ? new Date(r.submittedAt) : null,
    totalWorkHalfDays: r.totalWorkHalfDays,
    totalOvertimeHours: r.totalOvertimeHours,
    totalOnCall: r.totalOnCall,
    totalAmountCents: r.totalAmountCents,
    freelancer: { user: { name: r.freelancerName } },
    purchaseOrder: { number: r.poNumber, mission: { name: r.missionName } },
  };
}

export type { SpringRow };

/** CRA visibles : les siens pour un freelance, tous pour l'admin. */
export async function listTimesheets(user: CurrentUser) {
  if (usesSpring("timesheet")) return (await backend<SpringRow[]>("/api/timesheets")).data.map(fromSpringRow);
  return db.timesheet.findMany({
    where: user.role === "FREELANCE" ? { freelancer: { userId: user.id } } : timesheetScope(user),
    orderBy: [{ month: "desc" }],
    take: 50,
    select: {
      id: true,
      purchaseOrderId: true,
      month: true,
      status: true,
      totalWorkHalfDays: true,
      totalOvertimeHours: true,
      totalOnCall: true,
      totalAmountCents: true,
      freelancer: { select: { user: { select: { name: true } } } },
      purchaseOrder: { select: { number: true, mission: { select: { name: true } } } },
    },
  });
}
