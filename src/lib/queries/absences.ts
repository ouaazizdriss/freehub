import "server-only";
import type { AbsenceKind, MissionCapacity } from "@/lib/domain/absences";
import type { IsoDate } from "@/lib/domain/calendar";
import { backend } from "@/lib/backend/client";

export type AbsenceRow = { id: string; kind: AbsenceKind; start: IsoDate; end: IsoDate; comment: string | null };

/** Absences du freelance connecté (les plus récentes d'abord), servies par le module absence de Spring. */
export async function myAbsences(): Promise<AbsenceRow[]> {
  return (await backend<AbsenceRow[]>("/api/absences")).data;
}

/**
 * Tableau des absences du mois (Gantt + impact capacitaire), dans le périmètre :
 * freelance → lui-même ; manager → les freelances de ses missions ; admin → tous.
 * Un manager ne voit des absences que la partie qui tombe pendant le rattachement du freelance
 * à l'une de ses missions (pas d'arrêt maladie d'une autre mission), et jamais les commentaires.
 * Calculé par Spring (capacité avec le calendrier de fériés du pays de chaque mission).
 */
export type AbsenceBoard = {
  rows: { id: string; name: string; missions: string; absences: AbsenceRow[] }[];
  capacity: MissionCapacity[];
};

export async function absenceBoard(year: number, month1: number): Promise<AbsenceBoard> {
  const month = `${year}-${String(month1).padStart(2, "0")}`;
  return (await backend<AbsenceBoard>(`/api/absences/board?month=${month}`)).data;
}
