/**
 * Données de démonstration (reprend les personnes et missions fictives de la maquette), écrites avec node-postgres.
 * Idempotent : vide les tables puis recrée, en une seule transaction. NE PAS exécuter sur une base partagée.
 *   DATABASE_URL=postgresql://utilisateur:motdepasse@hôte:port/base npm run db:seed
 *   DATABASE_URL=jdbc:postgresql://hôte:port/base DATABASE_USER=… DATABASE_PASSWORD=… npm run db:seed   (variables du backend)
 * Schéma créé auparavant par les migrations Flyway (profil migrate du backend, backend/README.md). Outillage seulement :
 * jamais importé par le serveur Next.js, qui n'a aucun accès à la base.
 */
import { randomBytes, randomUUID } from "node:crypto";
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import pg from "pg";
import sharp from "sharp";
import { isoDate, isWeekend, monthDates, type IsoDate } from "../src/lib/domain/calendar";
import { computeTotals, type DayEntry } from "../src/lib/domain/timesheet";

type TimesheetStatus = "DRAFT" | "SUBMITTED" | "VALIDATED" | "REJECTED";

const DEMO_DOMAIN = "@demo.freelancehub.local";
const eur = (n: number) => Math.round(n * 100);

/**
 * Identifiant d'une nouvelle ligne : UUIDv7 en texte, comme `Ids.newId()` du backend (les colonnes sont en texte).
 * 48 bits d'horodatage en millisecondes, version 7, variante RFC 9562, le reste aléatoire.
 */
function newId(): string {
  const bytes = randomBytes(16);
  bytes.writeUIntBE(Date.now(), 0, 6);
  bytes[6] = (bytes[6] & 0x0f) | 0x70;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = bytes.toString("hex");
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

/** Instant UTC pour une colonne timestamp(3) sans fuseau : chaîne ISO (jamais un objet Date, converti en heure locale). */
const utc = (year: number, monthIndex0: number, day: number, hour: number) =>
  new Date(Date.UTC(year, monthIndex0, day, hour)).toISOString();

// ---------- Jours fériés 2026 ----------
// Maroc : fêtes religieuses = dates estimées (calendrier lunaire), à confirmer à l'annonce officielle.
// Liste à faire valider par les RH avant mise en production.
const HOLIDAYS: { country: "MA" | "FR"; date: IsoDate; label: string; tentative?: boolean }[] = [
  { country: "MA", date: "2026-01-01", label: "Nouvel An" },
  { country: "MA", date: "2026-01-11", label: "Manifeste de l'Indépendance" },
  { country: "MA", date: "2026-01-14", label: "Nouvel An amazigh" },
  { country: "MA", date: "2026-03-20", label: "Aïd al-Fitr", tentative: true },
  { country: "MA", date: "2026-03-21", label: "Aïd al-Fitr (2e jour)", tentative: true },
  { country: "MA", date: "2026-05-01", label: "Fête du Travail" },
  { country: "MA", date: "2026-05-27", label: "Aïd al-Adha", tentative: true },
  { country: "MA", date: "2026-05-28", label: "Aïd al-Adha (2e jour)", tentative: true },
  { country: "MA", date: "2026-06-16", label: "1er Moharram", tentative: true },
  { country: "MA", date: "2026-07-30", label: "Fête du Trône" },
  { country: "MA", date: "2026-08-14", label: "Allégeance Oued Ed-Dahab" },
  { country: "MA", date: "2026-08-20", label: "Révolution du Roi et du Peuple" },
  { country: "MA", date: "2026-08-21", label: "Fête de la Jeunesse" },
  { country: "MA", date: "2026-08-25", label: "Aïd al-Mawlid", tentative: true },
  { country: "MA", date: "2026-08-26", label: "Aïd al-Mawlid (2e jour)", tentative: true },
  { country: "MA", date: "2026-10-31", label: "Fête de l'Unité", tentative: true },
  { country: "MA", date: "2026-11-06", label: "Marche Verte" },
  { country: "MA", date: "2026-11-18", label: "Fête de l'Indépendance" },
  { country: "FR", date: "2026-01-01", label: "Jour de l'an" },
  { country: "FR", date: "2026-04-06", label: "Lundi de Pâques" },
  { country: "FR", date: "2026-05-01", label: "Fête du Travail" },
  { country: "FR", date: "2026-05-08", label: "Victoire 1945" },
  { country: "FR", date: "2026-05-14", label: "Ascension" },
  { country: "FR", date: "2026-05-25", label: "Lundi de Pentecôte" },
  { country: "FR", date: "2026-07-14", label: "Fête nationale" },
  { country: "FR", date: "2026-08-15", label: "Assomption" },
  { country: "FR", date: "2026-11-01", label: "Toussaint" },
  { country: "FR", date: "2026-11-11", label: "Armistice 1918" },
  { country: "FR", date: "2026-12-25", label: "Noël" },
];

const STAFF = [
  { email: "manager@demo.freelancehub.local", name: "Mehdi Tazi", role: "MANAGER" },
  { email: "manager2@demo.freelancehub.local", name: "Salma Berrada", role: "MANAGER" },
  { email: "admin@demo.freelancehub.local", name: "Inès Lahlou", role: "ADMIN" },
  { email: "finance@demo.freelancehub.local", name: "Youssef Kettani", role: "FINANCE" },
] as const;

// mission, PO, budget (j), manager, fin
const MISSIONS = [
  { name: "Refonte CRM", po: "PO-2026-0417", budgetDays: 480, manager: 0, end: "2026-12-31" },
  { name: "Agentic Center", po: "PO-2026-0502", budgetDays: 400, manager: 0, end: "2027-02-28" },
  { name: "Data Platform", po: "PO-2026-0311", budgetDays: 350, manager: 1, end: "2026-09-30" },
  { name: "Connect'in v3", po: "PO-2026-0450", budgetDays: 220, manager: 1, end: "2027-01-31" },
  { name: "Cyber — audit", po: "PO-2026-0288", budgetDays: 180, manager: 0, end: "2026-08-31" },
];

// nom, rôle, mission (index), TJM €, fin de contrat
const FREELANCERS = [
  { name: "Camille Rey", job: "Product designer", mission: 0, tjm: 620, end: "2026-12-31" },
  { name: "Karim Benali", job: "Data engineer", mission: 2, tjm: 640, end: "2026-09-30" },
  { name: "Léa Fontaine", job: "ML engineer", mission: 1, tjm: 710, end: "2027-02-28" },
  { name: "Thomas Marchand", job: "Consultant cyber", mission: 4, tjm: 780, end: "2026-08-31" },
  { name: "Sofia Amrani", job: "Dev front", mission: 3, tjm: 520, end: "2027-01-31" },
  { name: "Yanis Berger", job: "Dev back", mission: 0, tjm: 560, end: "2026-11-30" },
  { name: "Nadia Cherif", job: "UX researcher", mission: 3, tjm: 590, end: "2027-03-31" },
];

/** Absences de novembre (Gantt, impact capacitaire, report dans le CRA) */
const ABSENCES: Record<string, { kind: "LEAVE" | "UNAVAILABLE" | "SICK"; start: IsoDate; end: IsoDate; comment?: string }[]> = {
  "Camille Rey": [{ kind: "LEAVE", start: "2026-11-09", end: "2026-11-13", comment: "Congés posés" }],
  "Yanis Berger": [{ kind: "UNAVAILABLE", start: "2026-11-12", end: "2026-11-12", comment: "Formation" }],
  "Sofia Amrani": [{ kind: "SICK", start: "2026-11-02", end: "2026-11-03" }],
};

/**
 * Signature de démonstration : le nom en écriture manuscrite, rendu en PNG dans le stockage privé lu par le backend
 * (STORAGE_DIR, relatif au répertoire courant comme Spring).
 */
async function demoSignature(name: string): Promise<string> {
  const safe = name.replace(/[<>&"']/g, "");
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="520" height="160"><text x="20" y="105" font-family="URW Chancery L, Z003, cursive" font-style="italic" font-size="64" fill="#1A1A2E">${safe}</text><path d="M20 125 C 160 140, 320 110, 480 128" stroke="#1A1A2E" stroke-width="3" fill="none"/></svg>`;
  const key = `signatures/${randomUUID()}.png`;
  const file = path.resolve(process.env.STORAGE_DIR ?? "storage", key);
  // Clé générée ci-dessus (randomUUID), jamais issue d'une saisie
  // nosemgrep: fs-outside-storage-module
  await mkdir(path.dirname(file), { recursive: true });
  // nosemgrep: fs-outside-storage-module
  await writeFile(file, await sharp(Buffer.from(svg)).png().toBuffer());
  return key;
}

const slug = (name: string) =>
  name
    .normalize("NFD")
    .replace(/\p{Diacritic}/gu, "")
    .toLowerCase()
    .replace(/[^a-z]+/g, ".");

/** Mois type : travaillé sur jours ouvrés, avec quelques variations déterministes. */
function buildMonth(year: number, month1: number, holidays: Set<IsoDate>, seed: number): DayEntry[] {
  return monthDates(year, month1)
    .filter((d) => !isWeekend(d))
    .map((d, i): DayEntry => {
      const base = { date: d, workHalfDays: 2, absenceHalfDays: 0, overtimeHours: 0, onCall: false };
      if (holidays.has(d)) return { ...base, workHalfDays: 0 };
      if ((i + seed) % 11 === 0) return { ...base, workHalfDays: 1, absenceHalfDays: 1 };
      if ((i + seed) % 13 === 5) return { ...base, overtimeHours: 2 + (seed % 3) };
      if ((i + seed) % 9 === 4) return { ...base, onCall: true };
      return base;
    });
}

// Toutes les requêtes sont des constantes ; les valeurs passent en paramètres liés (jamais de SQL construit par
// concaténation). "updatedAt" n'a pas de valeur par défaut en base (Spring écrit now()) ; "createdAt" en a une.
const SQL = {
  realAccounts: `SELECT count(*)::int AS n FROM "User" WHERE right(email, length($1)) <> $1`,
  // Remise à zéro : TRUNCATE ne déclenche pas les triggers ligne à ligne qui verrouillent les CRA soumis/validés
  // (migration V6__lot6_lock_validated). Réservé aux bases de dev/test.
  reset: `TRUNCATE "AuditLog", "ReminderLog", "TimesheetDay", "Timesheet", "Contract", "PurchaseOrder", "Mission",
            "Signature", "FreelancerDocument", "Absence", "Freelancer", "User", "Holiday" RESTART IDENTITY CASCADE`,
  holiday: `INSERT INTO "Holiday" (id, country, date, label, tentative) VALUES ($1, $2, $3, $4, $5)`,
  user: `INSERT INTO "User" (id, email, name, role, "updatedAt") VALUES ($1, $2, $3, $4, now())`,
  mission: `INSERT INTO "Mission" (id, name, "managerId", country, "startDate", "endDate")
            VALUES ($1, $2, $3, 'MA', '2026-01-01', $4)`,
  purchaseOrder: `INSERT INTO "PurchaseOrder" (id, number, "missionId", "budgetHalfDays", "startDate", "endDate")
                  VALUES ($1, $2, $3, $4, '2026-01-01', $5)`,
  freelancer: `INSERT INTO "Freelancer" (id, "userId", "jobTitle", "updatedAt") VALUES ($1, $2, $3, now())`,
  signature: `INSERT INTO "Signature" (id, "freelancerId", "fileKey", "mimeType") VALUES ($1, $2, $3, 'image/png')`,
  absence: `INSERT INTO "Absence" (id, "freelancerId", kind, "startDate", "endDate", comment) VALUES ($1, $2, $3, $4, $5, $6)`,
  document: `INSERT INTO "FreelancerDocument" (id, "freelancerId", kind, "expiresAt") VALUES ($1, $2, $3, $4)`,
  contract: `INSERT INTO "Contract" (id, "freelancerId", "missionId", "dailyRateCents", "overtimeHourlyRateCents",
                                    "onCallRateCents", "startDate", "endDate")
             VALUES ($1, $2, $3, $4, $5, $6, '2026-01-01', $7)`,
  // Créé en brouillon avec ses jours, puis passé à son statut : les triggers de verrouillage (lot 6) refusent
  // d'insérer des jours sous un CRA déjà soumis ou validé.
  timesheet: `INSERT INTO "Timesheet" (id, "freelancerId", "purchaseOrderId", "contractId", month, status, "updatedAt")
              VALUES ($1, $2, $3, $4, $5, 'DRAFT', now())`,
  day: `INSERT INTO "TimesheetDay" (id, "timesheetId", date, "workHalfDays", "absenceHalfDays", half, "overtimeHours", "onCall")
        VALUES ($1, $2, $3, $4, $5, $6, $7, $8)`,
  finish: `UPDATE "Timesheet" SET status = $2, "dailyRateCents" = $3, "overtimeHourlyRateCents" = $4, "onCallRateCents" = $5,
                  "signatureKey" = $6, "totalWorkHalfDays" = $7, "totalAbsenceHalfDays" = $8, "totalOvertimeHours" = $9,
                  "totalOnCall" = $10, "totalAmountCents" = $11, "submittedAt" = $12, "validatedAt" = $13,
                  "validatedById" = $14, "updatedAt" = now()
            WHERE id = $1`,
  counts: `SELECT (SELECT count(*)::int FROM "User") AS users, (SELECT count(*)::int FROM "Timesheet") AS timesheets,
                  (SELECT count(*)::int FROM "TimesheetDay") AS days`,
} as const;

async function seed(db: pg.ClientBase) {
  // Garde-fou : la remise à zéro efface tout. Refus si la base contient un compte réel
  // (hors domaine de démo), sauf SEED_FORCE=true explicite.
  const real = (await db.query<{ n: number }>(SQL.realAccounts, [DEMO_DOMAIN])).rows[0]?.n ?? 0;
  if (real > 0 && process.env.SEED_FORCE !== "true") {
    throw new Error(
      `Refus : ${real} compte(s) réel(s) dans cette base. Seed réservé aux bases de démo (SEED_FORCE=true pour forcer).`,
    );
  }
  await db.query(SQL.reset);

  for (const h of HOLIDAYS) await db.query(SQL.holiday, [newId(), h.country, h.date, h.label, h.tentative ?? false]);
  const maHolidays = new Set(HOLIDAYS.filter((h) => h.country === "MA").map((h) => h.date));

  const managers: string[] = [];
  for (const s of STAFF) {
    const id = newId();
    await db.query(SQL.user, [id, s.email, s.name, s.role]);
    if (s.role === "MANAGER") managers.push(id);
  }

  const missions: { id: string; poId: string }[] = [];
  for (const m of MISSIONS) {
    const mission = { id: newId(), poId: newId() };
    await db.query(SQL.mission, [mission.id, m.name, managers[m.manager], m.end]);
    await db.query(SQL.purchaseOrder, [mission.poId, m.po, mission.id, m.budgetDays * 2, m.end]);
    missions.push(mission);
  }

  // Période de clôture en cours au 02/11/2026 : octobre 2026
  const period = { year: 2026, month1: 10 };
  const octoberStatus: TimesheetStatus[] = ["DRAFT", "SUBMITTED", "SUBMITTED", "SUBMITTED", "SUBMITTED", "SUBMITTED", "DRAFT"];

  for (const [i, f] of FREELANCERS.entries()) {
    const mission = missions[f.mission];
    const userId = newId();
    await db.query(SQL.user, [userId, `${slug(f.name)}${DEMO_DOMAIN}`, f.name, "FREELANCE"]);
    const freelancerId = newId();
    await db.query(SQL.freelancer, [freelancerId, userId, f.job]);
    // Nadia n'a pas encore déposé de signature (cas « À déposer » de la démo).
    const signatureKey = f.name === "Nadia Cherif" ? null : await demoSignature(f.name);
    if (signatureKey) await db.query(SQL.signature, [newId(), freelancerId, signatureKey]);
    for (const a of ABSENCES[f.name] ?? []) {
      await db.query(SQL.absence, [newId(), freelancerId, a.kind, a.start, a.end, a.comment ?? null]);
    }
    // Pièces justificatives (métadonnées seules) : cas variés pour le pilotage.
    const docs: { kind: "URSSAF" | "INSURANCE" | "KBIS"; expiresAt: IsoDate | null }[] = [
      { kind: "URSSAF", expiresAt: f.name === "Sofia Amrani" ? "2026-10-15" : "2027-03-31" },
      { kind: "INSURANCE", expiresAt: f.name === "Karim Benali" ? "2026-11-20" : "2027-06-30" },
      ...(f.name === "Nadia Cherif" ? [] : [{ kind: "KBIS" as const, expiresAt: null }]),
    ];
    for (const d of docs) await db.query(SQL.document, [newId(), freelancerId, d.kind, d.expiresAt]);

    const rates = { dailyRateCents: eur(f.tjm), overtimeHourlyRateCents: eur(95), onCallRateCents: eur(150) };
    const contractId = newId();
    await db.query(SQL.contract, [
      contractId,
      freelancerId,
      mission.id,
      rates.dailyRateCents,
      rates.overtimeHourlyRateCents,
      rates.onCallRateCents,
      f.end,
    ]);

    // Septembre validé + octobre selon la file, pour les contrats encore actifs
    const months: { year: number; month1: number; status: TimesheetStatus }[] = [];
    if (f.end >= "2026-09-30") months.push({ year: 2026, month1: 9, status: "VALIDATED" });
    if (f.end >= isoDate(period.year, period.month1, 31)) months.push({ ...period, status: octoberStatus[i] });

    for (const m of months) {
      const days = buildMonth(m.year, m.month1, maHolidays, i + m.month1);
      const totals = computeTotals(days, rates);
      const submitted = m.status !== "DRAFT";
      const timesheetId = newId();
      await db.query(SQL.timesheet, [timesheetId, freelancerId, mission.poId, contractId, isoDate(m.year, m.month1, 1)]);
      for (const d of days) {
        const half = d.workHalfDays === 1 ? "AM" : null;
        await db.query(SQL.day, [
          newId(),
          timesheetId,
          d.date,
          d.workHalfDays,
          d.absenceHalfDays,
          half,
          d.overtimeHours,
          d.onCall,
        ]);
      }
      await db.query(SQL.finish, [
        timesheetId,
        m.status,
        submitted ? rates.dailyRateCents : null,
        submitted ? rates.overtimeHourlyRateCents : null,
        submitted ? rates.onCallRateCents : null,
        submitted ? signatureKey : null,
        totals.workHalfDays,
        totals.absenceHalfDays,
        totals.overtimeHours,
        totals.onCall,
        totals.amountCents,
        submitted ? utc(m.year, m.month1, 1, 17) : null,
        m.status === "VALIDATED" ? utc(m.year, m.month1, 3, 8) : null,
        m.status === "VALIDATED" ? managers[MISSIONS[f.mission].manager] : null,
      ]);
    }
  }

  return (await db.query<{ users: number; timesheets: number; days: number }>(SQL.counts)).rows[0];
}

/**
 * Connexion : DATABASE_URL au format node-postgres (postgresql://utilisateur:motdepasse@hôte:port/base), ou au format
 * du backend (jdbc:postgresql://hôte:port/base avec DATABASE_USER et DATABASE_PASSWORD) : mêmes variables que Spring.
 */
function connectionString(env: NodeJS.ProcessEnv): string {
  const url = env.DATABASE_URL?.trim() ?? "";
  if (!url.startsWith("jdbc:")) return url;
  const u = new URL(url.slice("jdbc:".length));
  if (env.DATABASE_USER) u.username = env.DATABASE_USER;
  if (env.DATABASE_PASSWORD) u.password = env.DATABASE_PASSWORD;
  return u.toString();
}

async function main() {
  if (process.env.NODE_ENV === "production") throw new Error("Seed de démo interdit en production");
  if (!process.env.DATABASE_URL?.trim()) {
    throw new Error(
      "DATABASE_URL (postgresql://… ou jdbc:postgresql://… avec DATABASE_USER) est obligatoire : base de démo ou de test.",
    );
  }
  // Sessions en UTC, comme le backend : colonnes timestamp(3) sans fuseau (ADR-0028).
  const db = new pg.Client({ connectionString: connectionString(process.env), options: "-c TimeZone=UTC" });
  await db.connect();
  try {
    await db.query("BEGIN");
    const counts = await seed(db);
    await db.query("COMMIT");
    console.log("Seed OK", counts);
  } catch (e) {
    await db.query("ROLLBACK").catch(() => {});
    throw e;
  } finally {
    await db.end();
  }
}

main().catch((e) => {
  console.error(e instanceof Error ? e.message : e);
  process.exit(1);
});
