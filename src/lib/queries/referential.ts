import "server-only";
import type { Alert, DocumentKind, DocumentState, FreelancerStatus, PoLevel } from "@/lib/domain/alerts";
import type { IsoDate } from "@/lib/domain/calendar";
import type { Role } from "@/lib/domain/enums";
import { backend, orNull } from "@/lib/backend/client";

/** Profils du référentiel : ADMIN (Achats) modifie, MANAGER consulte son périmètre. */
export const REFERENTIAL_VIEWERS: readonly Role[] = ["MANAGER", "ADMIN"];
export const REFERENTIAL_EDITORS: readonly Role[] = ["ADMIN"];
export const PILOTAGE_VIEWERS: readonly Role[] = ["MANAGER", "ADMIN", "FINANCE"];

/*
 * Lectures du référentiel et du pilotage, servies par les modules referential et reporting de Spring. Le périmètre de
 * l'utilisateur de la session est appliqué par Spring dans ses requêtes (hors périmètre : absent de la liste, 404).
 */

export type FreelancerRow = {
  id: string;
  name: string;
  email: string;
  jobTitle: string | null;
  active: boolean;
  missionName: string | null;
  poNumber: string | null;
  dailyRateCents: number | null;
  currency: string;
  poBudgetHalfDays: number | null;
  poConsumedHalfDays: number | null;
  contractEnd: IsoDate | null;
  documents: Record<string, DocumentState>;
  status: FreelancerStatus;
};

/** Portefeuille : un freelance par ligne, avec son contrat de référence (en cours, sinon le plus récent). */
export async function listFreelancers(): Promise<FreelancerRow[]> {
  return (await backend<FreelancerRow[]>("/api/referential/freelancers")).data;
}

export type MissionWithOrders = {
  id: string;
  name: string;
  country: string;
  startDate: IsoDate;
  endDate: IsoDate;
  manager: { id: string; name: string };
  purchaseOrders: {
    id: string;
    number: string;
    budgetHalfDays: number;
    currency: string;
    startDate: IsoDate;
    endDate: IsoDate;
    consumedHalfDays: number;
  }[];
  _count: { contracts: number };
};

/** Missions du périmètre avec leurs bons de commande et la consommation de chacun. */
export async function listMissions(): Promise<MissionWithOrders[]> {
  return (await backend<MissionWithOrders[]>("/api/referential/missions")).data;
}

/** Fiche freelance : la clé de stockage des pièces ne sort jamais de Spring (`hasFile` seulement). */
export type FreelancerDetail = {
  id: string;
  jobTitle: string;
  company: string | null;
  siret: string | null;
  user: { id: string; name: string; email: string; active: boolean };
  documents: {
    id: string;
    kind: DocumentKind;
    fileName: string | null;
    sizeBytes: number | null;
    /** Instant ISO du dépôt */
    uploadedAt: string;
    expiresAt: IsoDate | null;
    hasFile: boolean;
  }[];
  contracts: {
    id: string;
    startDate: IsoDate;
    endDate: IsoDate;
    dailyRateCents: number;
    overtimeHourlyRateCents: number;
    onCallRateCents: number;
    currency: string;
    mission: { id: string; name: string };
    _count: { timesheets: number };
    /** CRA soumis ou validés : taux figés (même règle que la modification d'un contrat) */
    submittedCount: number;
  }[];
};

/** Fiche freelance dans le périmètre de l'utilisateur, sinon null. */
export async function getFreelancer(id: string): Promise<FreelancerDetail | null> {
  const detail = await orNull(backend<FreelancerDetail>(`/api/referential/freelancers/${encodeURIComponent(id)}`));
  return detail?.data ?? null;
}

export async function listManagers(): Promise<{ id: string; name: string }[]> {
  return (await backend<{ id: string; name: string }[]>("/api/referential/managers")).data;
}

export async function listMissionOptions(): Promise<{ id: string; name: string; startDate: IsoDate; endDate: IsoDate }[]> {
  return (await backend<{ id: string; name: string; startDate: IsoDate; endDate: IsoDate }[]>("/api/referential/mission-options"))
    .data;
}

// ---------- Tableau de bord ----------

/** Données du pilotage pour la période de clôture en cours (`GET /api/reporting/dashboard`, alertes comprises). */
export type Dashboard = {
  period: { year: number; month1: number; deadline: IsoDate; label: string };
  late: { label: string; deadline: IsoDate; count: number };
  kpis: {
    activeFreelancers: number;
    activeMissions: number;
    billedHalfDays: number;
    budgetHalfDays: number;
    consumedHalfDays: number;
    late: number;
    missing: number;
  };
  closing: { expected: number; validated: number; toValidate: number; missing: number };
  missions: { id: string; mission: string; po: string; budgetHalfDays: number; consumedHalfDays: number; level: PoLevel }[];
  /** Une alerte sans lien porte `href: null` */
  alerts: (Omit<Alert, "href"> & { href?: string | null })[];
};

/**
 * Données du pilotage dans le périmètre de l'utilisateur, calculées par le module reporting de Spring dans ses vues,
 * avec sa propre date du jour (même fuseau métier).
 */
export async function dashboard(): Promise<Dashboard> {
  return (await backend<Dashboard>("/api/reporting/dashboard")).data;
}
