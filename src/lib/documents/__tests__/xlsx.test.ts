import ExcelJS from "exceljs";
import { describe, expect, it } from "vitest";
import type { TimesheetDocument } from "../content";
import { safeCell } from "../safe-cell";
import { monthlyWorkbook, timesheetWorkbook } from "../xlsx";

const PAYLOAD = '=HYPERLINK("https://evil.example","Ouvrir")';

function doc(overrides: Partial<TimesheetDocument> = {}): TimesheetDocument {
  return {
    id: "ts_1",
    status: "VALIDATED",
    year: 2026,
    month1: 9,
    freelancerName: PAYLOAD,
    company: "+cmd|' /C calc'!A0",
    missionName: "@SUM(1+1)*cmd|' /C calc'!A0",
    poNumber: "-2+3",
    currency: "EUR",
    rates: { dailyRateCents: 50000, overtimeHourlyRateCents: 0, onCallRateCents: 0 },
    totals: { workHalfDays: 2, absenceHalfDays: 0, overtimeHours: 0, onCall: 0, amountCents: 50000 },
    days: [{ date: "2026-09-01", workHalfDays: 2, absenceHalfDays: 0, overtimeHours: 0, onCall: false }],
    holidays: new Map(),
    submittedAt: null,
    validatedAt: null,
    authCode: "CRA-TEST",
    signatureKey: null,
    ...overrides,
  } as unknown as TimesheetDocument;
}

async function textCells(buffer: Buffer): Promise<string[]> {
  const book = new ExcelJS.Workbook();
  await book.xlsx.load(buffer as unknown as ArrayBuffer);
  const values: string[] = [];
  book.eachSheet((sheet) =>
    sheet.eachRow((row) =>
      row.eachCell((cell) => {
        expect(cell.type, `cellule ${cell.address} de type formule`).not.toBe(ExcelJS.ValueType.Formula);
        if (typeof cell.value === "string") values.push(cell.value);
      }),
    ),
  );
  return values;
}

describe("SEC-05 : exports Excel sans injection de formule", () => {
  it.each([
    ["CRA unitaire", () => timesheetWorkbook(doc())],
    ["export mensuel", () => monthlyWorkbook([doc(), doc({ id: "ts_2" })])],
  ])("%s : aucune chaîne ne commence par un caractère de formule", async (_label, build) => {
    const cells = await textCells(await build());
    expect(cells).toContain(`'${PAYLOAD}`);
    for (const value of cells) expect(value, value).not.toMatch(/^[=+\-@\t\r]/);
  });
});

describe("safeCell", () => {
  it.each(["=1+1", "+1", "-1", "@A1", "\tx", "\rx"])("préfixe %j", (v) => expect(safeCell(v)).toBe(`'${v}`));
  it.each(["Camille Rey", "PO-2026-0417", "", "1-2"])("laisse %j intact", (v) => expect(safeCell(v)).toBe(v));
});
