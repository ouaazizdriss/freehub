/**
 * Génère les cas de référence des e-mails pour le backend Spring (backend/src/test/resources/golden/mail-cases.json).
 * Exécute les modèles TypeScript réels (notify.ts) et les formats de calendar.ts : le module notification de Spring
 * (E6) doit reproduire chaque objet et chaque texte à l'octet près (MailTemplatesGoldenTest).
 * Import dynamique : notify.ts importe security-log.ts, qui crée le client Prisma au chargement (aucune requête).
 *   GOLDEN_EXPORT=1 DATABASE_URL=postgresql://unused@localhost/x npx vitest run src/__tests__/golden-mail-export.test.ts
 */
import { writeFileSync } from "node:fs";
import { describe, it } from "vitest";

const APP_URL = "https://hub.example.test//";

type Input = Record<string, string | number>;
type Case = { name: string; template: string; input: Input };

const odd = 'Zoé "Zaza" L\'Hôte $1 \\ %s {} 😀';
const cases: Case[] = [
  {
    name: "validated",
    template: "timesheetValidated",
    input: {
      to: "camille.rey@example.com",
      name: "Camille Rey",
      year: 2026,
      month1: 10,
      mission: "Refonte SI Achats",
      decidedBy: "Mehdi Tazi",
    },
  },
  {
    name: "validated-odd",
    template: "timesheetValidated",
    input: { to: "x@y.z", name: odd, year: 2027, month1: 2, mission: odd, decidedBy: odd },
  },
  {
    name: "rejected",
    template: "timesheetRejected",
    input: {
      to: "camille.rey@example.com",
      name: "Camille Rey",
      year: 2026,
      month1: 8,
      mission: "Refonte SI",
      reason: "Merci de corriger le 3 : « astreinte » manquante.\nEt le 4.",
      decidedBy: "Inès Lahlou",
    },
  },
  {
    name: "submitted",
    template: "timesheetSubmitted",
    input: {
      to: "mehdi.tazi@example.com",
      managerName: "Mehdi Tazi",
      freelancer: "Camille Rey",
      year: 2026,
      month1: 12,
      mission: "Refonte SI",
    },
  },
  {
    name: "submitted-odd",
    template: "timesheetSubmitted",
    input: { to: "m@x.fr", managerName: odd, freelancer: odd, year: 2030, month1: 1, mission: odd },
  },
  {
    name: "reminder-j3",
    template: "reminder",
    input: { to: "c@x.fr", name: "Camille Rey", year: 2026, month1: 11, deadline: "2026-12-05", kind: "J-3" },
  },
  {
    name: "reminder-late",
    template: "reminder",
    input: { to: "c@x.fr", name: "Camille Rey", year: 2026, month1: 12, deadline: "2027-01-05", kind: "LATE" },
  },
  {
    name: "absence-declared-leave",
    template: "absenceDeclared",
    input: {
      to: "m@x.fr",
      managerName: "Mehdi Tazi",
      freelancer: "Camille Rey",
      kind: "LEAVE",
      start: "2026-12-01",
      end: "2026-12-05",
    },
  },
  {
    name: "absence-declared-sick",
    template: "absenceDeclared",
    input: { to: "m@x.fr", managerName: odd, freelancer: odd, kind: "SICK", start: "2026-08-15", end: "2026-08-31" },
  },
  {
    name: "absence-cancelled-unavailable",
    template: "absenceCancelled",
    input: {
      to: "m@x.fr",
      managerName: "Salma Berrada",
      freelancer: "Yanis Alaoui",
      kind: "UNAVAILABLE",
      start: "2027-01-01",
      end: "2027-02-01",
    },
  },
  {
    name: "absence-cancelled-leave",
    template: "absenceCancelled",
    input: {
      to: "m@x.fr",
      managerName: "Mehdi Tazi",
      freelancer: "Camille Rey",
      kind: "LEAVE",
      start: "2028-02-29",
      end: "2028-03-02",
    },
  },
  {
    name: "account-linked",
    template: "accountLinked",
    input: { to: "camille.rey@example.com", name: "Camille Rey" },
  },
  {
    name: "account-linked-odd",
    template: "accountLinked",
    input: { to: "x@y.z", name: odd },
  },
];

const months = [...Array.from({ length: 12 }, (_, i) => ({ year: 2026, month1: i + 1 })), { year: 2030, month1: 12 }];
const dates = ["2026-01-01", "2026-02-01", "2026-03-31", "2026-08-15", "2026-12-05", "2027-01-05", "2028-02-29"];
const masks = ["camille.rey@example.com", "a@b", "@x.fr", "abc", "", "x@", "a@b@c", "é@x.fr", "😀@x.fr"];
const headers = ["a\r\nb", "\n  x  \r", "Objet ligne", " nbsp ", "﻿bom", "tab\tinside", "mixte \r\r\n\n fin", "  bord 　"];

describe.skipIf(!process.env.GOLDEN_EXPORT)("export des cas de référence des e-mails", () => {
  it("écrit mail-cases.json", async () => {
    process.env.APP_URL = APP_URL;
    const notify = await import("@/lib/notify");
    const { maskEmail } = await import("@/lib/security-log");
    const { formatLongDate, formatMonth } = await import("@/lib/domain/calendar");
    const s = (v: string | number) => String(v);
    const month = (i: Input) => formatMonth(Number(i.year), Number(i.month1));
    const render = ({ template, input: i }: Case) => {
      switch (template) {
        case "timesheetValidated":
          return notify.timesheetValidatedMail({
            to: s(i.to),
            name: s(i.name),
            month: month(i),
            mission: s(i.mission),
            decidedBy: s(i.decidedBy),
          });
        case "timesheetRejected":
          return notify.timesheetRejectedMail({
            to: s(i.to),
            name: s(i.name),
            month: month(i),
            mission: s(i.mission),
            reason: s(i.reason),
            decidedBy: s(i.decidedBy),
          });
        case "timesheetSubmitted":
          return notify.timesheetSubmittedMail({
            to: s(i.to),
            managerName: s(i.managerName),
            freelancer: s(i.freelancer),
            month: month(i),
            mission: s(i.mission),
          });
        case "reminder":
          return notify.reminderMail({
            to: s(i.to),
            name: s(i.name),
            month: month(i),
            deadline: formatLongDate(s(i.deadline)),
            kind: i.kind as "J-3" | "LATE",
          });
        case "absenceDeclared":
        case "absenceCancelled": {
          const p = {
            to: s(i.to),
            managerName: s(i.managerName),
            freelancer: s(i.freelancer),
            kind: i.kind as "LEAVE" | "UNAVAILABLE" | "SICK",
            start: s(i.start),
            end: s(i.end),
          };
          return template === "absenceDeclared" ? notify.absenceDeclaredMail(p) : notify.absenceCancelledMail(p);
        }
        case "accountLinked":
          return notify.accountLinkedMail({ to: s(i.to), name: s(i.name) });
        default:
          throw new Error(template);
      }
    };
    const out = {
      generatedBy: "src/__tests__/golden-mail-export.test.ts",
      appUrl: APP_URL,
      mails: cases.map((c) => ({ ...c, expected: render(c) })),
      months: months.map((m) => ({ ...m, label: formatMonth(m.year, m.month1) })),
      longDates: dates.map((date) => ({ date, label: formatLongDate(date) })),
      masks: masks.map((input) => ({ input, output: maskEmail(input) })),
      headers: headers.map((input) => ({ input, output: notify.header(input) })),
    };
    writeFileSync("backend/src/test/resources/golden/mail-cases.json", JSON.stringify(out, null, 2) + "\n");
  });
});
