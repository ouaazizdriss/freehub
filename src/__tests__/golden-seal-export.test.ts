/**
 * Génère les cas de référence du scellement pour le backend Spring (backend/src/test/resources/golden/).
 * Import dynamique : content.ts crée le client Prisma au chargement (DATABASE_URL factice suffit, aucune requête).
 * Exécute les fonctions TypeScript réelles (canonicalContent, sha256, computeAuthCode) : le portage Java
 * doit reproduire chaque octet, sinon les codes des PDF déjà émis ne se vérifieraient plus.
 *   GOLDEN_EXPORT=1 DATABASE_URL=postgresql://unused@localhost/x npx vitest run src/__tests__/golden-seal-export.test.ts
 */
import { writeFileSync } from "node:fs";
import { describe, it } from "vitest";
import type { TimesheetDocument } from "@/lib/documents/content";

const SECRET = "golden-secret-0123456789-abcdefghijklmnop"; // gitleaks:allow (clé synthétique des cas golden, E8-SEC-11)

type Case = Omit<TimesheetDocument, "holidays" | "submittedAt" | "authCode"> & { name: string };

const day = (date: string, w: number, a: number, half: "AM" | "PM" | null, ot = 0, onCall = false, reason: string | null = null) => ({
  date, workHalfDays: w, absenceHalfDays: a, half, overtimeHours: ot, onCall, comment: "ignoré par l'empreinte", exceptionReason: reason,
});

const base: Case = {
  name: "submitted-basic",
  id: "cm3abcdefghijklmnop0001",
  status: "SUBMITTED",
  year: 2026,
  month1: 10,
  freelancerName: "Driss Ouaaziz",
  company: "DO Conseil SARL",
  missionName: "Refonte SI Achats",
  poNumber: "PO-2026-0042",
  managerName: "Claire Martin",
  currency: "EUR",
  signatureHash: "3f2a",
  validatedByName: null,
  rates: { dailyRateCents: 65000, overtimeHourlyRateCents: 9000, onCallRateCents: 15000 },
  totals: { workHalfDays: 41, absenceHalfDays: 1, overtimeHours: 3, onCall: 2, amountCents: 1_389_500 },
  days: [day("2026-10-01", 2, 0, null, 0, false), day("2026-10-02", 1, 1, "AM"), day("2026-10-04", 2, 0, null, 3, true, "Mise en production")],
  validatedAt: null,
  signatureKey: "signatures/abc123.png",
};

const cases: Case[] = [
  base,
  { ...base, name: "validated", status: "VALIDATED", validatedAt: new Date("2026-11-03T08:15:00.000Z"), validatedByName: "Claire Martin" },
  { ...base, name: "validated-null-date", status: "VALIDATED", validatedAt: null, validatedByName: null },
  { ...base, name: "rejected-status-ignores-validation", status: "REJECTED", validatedAt: new Date("2026-11-03T08:15:00.123Z"), validatedByName: "X" },
  { ...base, name: "no-company-no-signature", company: null, signatureKey: null, signatureHash: null, days: [] },
  {
    ...base,
    name: "unicode-and-escapes",
    freelancerName: "Zoé \"Zaza\" L'Hôte \\ ç é 😀     \u007f",
    company: "Ctrl\u0001\u001f\b\f\n\r\t fin",
    missionName: "Lone \ud800 high, lone \udc00 low, pair 😀",
    poNumber: "ſK-éß/12",
    days: [day("2026-10-05", 0, 2, null, 0, false, "Motif « férié » — Aïd\n2ᵉ jour")],
  },
  { ...base, name: "short-po", poNumber: "7", month1: 1, year: 2030 },
  { ...base, name: "empty-po", poNumber: "--/--", year: 2099, month1: 12 },
  { ...base, name: "long-po", poNumber: "abc-123-xyz-9876543" },
  { ...base, name: "big-amount", totals: { ...base.totals, amountCents: 2_147_483_647 } },
];

describe.skipIf(!process.env.GOLDEN_EXPORT)("export des cas de référence du scellement", () => {
  it("écrit seal-cases.json", async () => {
    const { computeAuthCode, sha256 } = await import("@/lib/documents/auth-code");
    const { canonicalContent } = await import("@/lib/documents/content");
    const out = cases.map(({ name, ...doc }) => {
      const canonical = canonicalContent({ ...doc, holidays: new Map(), submittedAt: null, authCode: null } as TimesheetDocument);
      const contentHash = sha256(canonical);
      const code = computeAuthCode(
        { id: doc.id, status: doc.status, contentHash, poNumber: doc.poNumber, year: doc.year, month1: doc.month1 },
        SECRET,
      );
      return { name, doc: { ...doc, validatedAt: doc.validatedAt?.toISOString() ?? null }, canonical, contentHash, code };
    });
    writeFileSync(
      "backend/src/test/resources/golden/seal-cases.json",
      JSON.stringify({ secret: SECRET, generatedBy: "src/__tests__/golden-seal-export.test.ts", cases: out }, null, 2) + "\n",
    );
  });
});
