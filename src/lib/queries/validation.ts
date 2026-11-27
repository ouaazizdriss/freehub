import "server-only";
import type { CurrentUser } from "@/lib/auth/dal";
import type { AttentionPoint } from "@/lib/domain/attention";
import { formatDateTime, type IsoDate } from "@/lib/domain/calendar";
import type { EditableDay, Period } from "@/lib/domain/cra-editor";
import type { Role, TimesheetStatus } from "@/lib/domain/enums";
import { backend, orNull } from "@/lib/backend/client";
import { fromSpringRow, type SpringRow } from "./cra";

/** Rôles qui voient la file ; seuls MANAGER (son périmètre) et ADMIN peuvent décider. */
export const VALIDATION_VIEWERS: readonly Role[] = ["MANAGER", "ADMIN", "FINANCE"];
export const VALIDATION_DECIDERS: readonly Role[] = ["MANAGER", "ADMIN"];

export function canDecide(user: CurrentUser) {
  return VALIDATION_DECIDERS.includes(user.role);
}

export const QUEUE_FILTERS = {
  SUBMITTED: { label: "À valider", statuses: ["SUBMITTED"] },
  VALIDATED: { label: "Validés", statuses: ["VALIDATED"] },
  REJECTED: { label: "À corriger", statuses: ["REJECTED"] },
  ALL: { label: "Tous", statuses: ["SUBMITTED", "VALIDATED", "REJECTED"] },
} as const satisfies Record<string, { label: string; statuses: TimesheetStatus[] }>;
export type QueueFilter = keyof typeof QUEUE_FILTERS;

/** Nombre de CRA par filtre de la file, dans le périmètre de l'utilisateur (Spring). */
export async function queueCounts(): Promise<Record<QueueFilter, number>> {
  return (await backend<Record<QueueFilter, number>>("/api/timesheets/queue/counts")).data;
}

/** File de validation (200 CRA au plus, le total est indiqué à côté) : plus ancien dépôt d'abord pour « À valider ». */
export async function listQueue(filter: QueueFilter) {
  const rows = (await backend<SpringRow[]>(`/api/timesheets/queue?filter=${filter}`)).data;
  return rows.map((r) => {
    const row = fromSpringRow(r);
    return {
      id: row.id,
      month: row.month,
      status: row.status,
      submittedAt: row.submittedAt,
      totalWorkHalfDays: row.totalWorkHalfDays,
      totalOvertimeHours: row.totalOvertimeHours,
      totalAmountCents: row.totalAmountCents,
      freelancer: row.freelancer,
      purchaseOrder: row.purchaseOrder,
    };
  });
}

export type QueueRow = Awaited<ReturnType<typeof listQueue>>[number];

/**
 * Détail d'un CRA pour la validation (DTO de `GET /api/timesheets/{id}/review`) : seuls les champs affichés partent
 * vers le navigateur (pas d'e-mail, d'identifiants internes, de budget PO ni de payload d'audit brut). Points
 * d'attention calculés par Spring ; dates de l'historique formatées ici (fuseau métier).
 */
export type ValidationDetail = {
  id: string;
  status: TimesheetStatus;
  version: number;
  year: number;
  month1: number;
  freelancerName: string;
  missionName: string;
  poNumber: string;
  rejectionReason: string | null;
  dailyRateCents: number | null;
  totalWorkHalfDays: number;
  totalOvertimeHours: number;
  totalAmountCents: number;
  days: EditableDay[];
  holidays: { date: IsoDate; label: string; tentative: boolean }[];
  periods: Period[];
  points: AttentionPoint[];
  history: { id: string; action: string; actorName: string | null; at: string; reason: string | null }[];
};

/** Détail d'un CRA dans le périmètre de l'utilisateur (null sinon : 404 de Spring, pas de fuite d'existence). */
export async function getValidationDetail(id: string): Promise<ValidationDetail | null> {
  const detail = await orNull(backend<ValidationDetail>(`/api/timesheets/${encodeURIComponent(id)}/review`).then((r) => r.data));
  return detail ? { ...detail, history: detail.history.map((h) => ({ ...h, at: formatDateTime(h.at) })) } : null;
}
