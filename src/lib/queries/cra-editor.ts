import "server-only";
import { formatDateTime, type IsoDate } from "@/lib/domain/calendar";
import type { EditableDay, Period } from "@/lib/domain/cra-editor";
import type { TimesheetStatus } from "@/lib/domain/enums";
import type { Rates } from "@/lib/domain/timesheet";
import { backend, orNull } from "@/lib/backend/client";

/** Écran de saisie d'un freelance (`GET /api/timesheets/editor`), dates de soumission et de validation formatées ici. */
export type CraEditorData = {
  year: number;
  month1: number;
  /** Mois "YYYY-MM" voisins accessibles (du premier mois sous contrat au mois courant) */
  nav: { prev: string | null; next: string | null };
  /** Imputations du mois : une par bon de commande */
  choices: { poId: string; label: string }[];
  signature: { version: number } | null;
  editor: {
    /** Propriétaire de la saisie : clé de la copie locale hors ligne */
    ownerId: string;
    timesheetId: string | null;
    poId: string;
    missionName: string;
    poNumber: string;
    currency: string;
    rates: Rates;
    mixedRates: boolean;
    periods: Period[];
    /** Mois pas encore commencé : consultation seule */
    future: boolean;
    holidays: { date: IsoDate; label: string; tentative: boolean }[];
    declaredAbsences: IsoDate[];
    poRemainingHalfDays: number;
    status: TimesheetStatus;
    version: number | null;
    rejectionReason: string | null;
    /** Formatées côté serveur (fuseau métier) : cf. formatDateTime. */
    submittedAt: string | null;
    validatedAt: string | null;
    days: EditableDay[];
  } | null;
};

/**
 * Données de l'écran de saisie pour le freelance connecté, servies par le module timesheet de Spring.
 * Renvoie null si l'utilisateur n'a pas de fiche freelance (404).
 */
export async function loadCraEditor(year: number, month1: number, poId: string | undefined): Promise<CraEditorData | null> {
  const month = `${year}-${String(month1).padStart(2, "0")}`;
  const query = `month=${month}${poId ? `&poId=${encodeURIComponent(poId)}` : ""}`;
  const data = await orNull(backend<CraEditorData>(`/api/timesheets/editor?${query}`).then((r) => r.data));
  if (!data) return null;
  if (!data.editor) return { ...data, editor: null };
  const e = data.editor;
  return {
    ...data,
    editor: {
      ...e,
      // Instants ISO renvoyés par Spring
      submittedAt: e.submittedAt ? formatDateTime(e.submittedAt, "long") : null,
      validatedAt: e.validatedAt ? formatDateTime(e.validatedAt, "long") : null,
    },
  };
}
