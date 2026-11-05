import ExcelJS from "exceljs";

declare function safeCell(v: string | null): string;
type Doc = { freelancerName: string; missionName: string; poNumber: string; days: { comment: string | null }[] };

export function build(doc: Doc) {
  const book = new ExcelJS.Workbook();
  const sheet = book.addWorksheet("Synthèse");

  // ruleid: excel-formula-injection
  sheet.addRow({ freelancer: doc.freelancerName, days: 3 });

  // ok: excel-formula-injection
  sheet.addRow({ freelancer: safeCell(doc.freelancerName), days: 3 });

  const rows = [];
  for (const d of doc.days) rows.push({ comment: d.comment, mission: doc.missionName });
  // ruleid: excel-formula-injection
  sheet.addRows(rows);

  // ruleid: excel-formula-injection
  sheet.getCell("A1").value = doc.poNumber;

  // ok: excel-formula-injection
  sheet.getCell("A2").value = 42;

  // ok: excel-formula-injection
  sheet.addRow({ total: "Total", amount: 1200 });
}
