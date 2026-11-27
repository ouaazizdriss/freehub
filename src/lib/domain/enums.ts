/**
 * Énumérations du schéma PostgreSQL (types "Role", "TimesheetStatus") telles que les renvoie le backend Spring.
 * Module pur : utilisable dans le navigateur (sidebar, pastilles) et sur le serveur.
 */
export const ROLES = ["FREELANCE", "MANAGER", "ADMIN", "FINANCE"] as const;
export type Role = (typeof ROLES)[number];

export const TIMESHEET_STATUSES = ["DRAFT", "SUBMITTED", "VALIDATED", "REJECTED"] as const;
export type TimesheetStatus = (typeof TIMESHEET_STATUSES)[number];
