import "server-only";
import type { TimesheetStatus } from "@/lib/domain/enums";
import { backend } from "@/lib/backend/client";

/** Ligne de CRA renvoyée par le module timesheet de Spring (liste, file de validation). */
export type SpringRow = {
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

/** Ligne de la réponse Spring → forme attendue par les pages (dates en `Date`, noms imbriqués). */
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

/** CRA de l'utilisateur de la session : les siens pour un freelance, ceux de son périmètre sinon (appliqué par Spring). */
export async function listTimesheets() {
  return (await backend<SpringRow[]>("/api/timesheets")).data.map(fromSpringRow);
}
