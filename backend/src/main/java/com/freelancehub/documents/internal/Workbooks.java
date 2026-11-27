package com.freelancehub.documents.internal;

import com.freelancehub.timesheet.SealedDocument;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Exports Excel (.xlsx, cellules typées, format monétaire, en-têtes figés), port de {@code xlsx.ts} :
 * CRA unitaire (« Détail jours » + « Synthèse ») et export mensuel (« Synthèse » + « Détail jours »).
 * Toute chaîne saisie par un utilisateur passe par {@link Fr#safeCell} (invariant 7).
 */
final class Workbooks {

    private static final Map<String, String> STATUS = Map.of("DRAFT", "Brouillon", "SUBMITTED", "Soumis",
            "VALIDATED", "Validé", "REJECTED", "À corriger");
    private static final String[] WEEKDAYS = {"lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche"};

    private Workbooks() {}

    static byte[] timesheet(SealedDocument doc) {
        return build(List.of(doc), false);
    }

    static byte[] monthly(List<SealedDocument> docs) {
        return build(docs, true);
    }

    private static byte[] build(List<SealedDocument> docs, boolean monthly) {
        try (XSSFWorkbook book = new XSSFWorkbook()) {
            book.getProperties().getCoreProperties().setCreator("Freelance Hub");
            Styles st = new Styles(book);
            if (monthly) {
                summary(book, st, docs);
                detail(book, st, docs, true);
            } else {
                detail(book, st, docs, false);
                summary(book, st, docs);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final class Styles {
        final XSSFWorkbook book;
        final CellStyle header, date, monthYear, oneDecimal, bold;
        final Map<String, CellStyle> money = new HashMap<>();
        final Map<String, CellStyle> boldMoney = new HashMap<>();

        Styles(XSSFWorkbook book) {
            this.book = book;
            XSSFFont font = book.createFont();
            font.setBold(true);
            font.setColor(new XSSFColor(new byte[] {(byte) 0x1E, (byte) 0x6B, (byte) 0x4C}));
            XSSFCellStyle h = book.createCellStyle();
            h.setFont(font);
            h.setFillForegroundColor(new XSSFColor(new byte[] {(byte) 0xE7, (byte) 0xF6, (byte) 0xEF}));
            h.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header = h;
            date = format("dd/mm/yyyy", false);
            monthYear = format("mm/yyyy", false);
            oneDecimal = format("0.0", false);
            XSSFFont b = book.createFont();
            b.setBold(true);
            bold = book.createCellStyle();
            bold.setFont(b);
        }

        CellStyle format(String fmt, boolean isBold) {
            CellStyle s = book.createCellStyle();
            s.setDataFormat(book.createDataFormat().getFormat(fmt));
            if (isBold) {
                XSSFFont b = book.createFont();
                b.setBold(true);
                s.setFont(b);
            }
            return s;
        }

        CellStyle money(String currency, boolean isBold) {
            String symbol = "EUR".equals(currency) ? "€" : currency.replaceAll("[^A-Z]", "");
            return (isBold ? boldMoney : money).computeIfAbsent(currency, c -> format("#,##0.00 \"" + symbol + "\"", isBold));
        }
    }

    private static void header(Sheet sheet, Styles st, String[] titles, int[] widths) {
        Row row = sheet.createRow(0);
        for (int i = 0; i < titles.length; i++) {
            var cell = row.createCell(i);
            cell.setCellValue(titles[i]);
            cell.setCellStyle(st.header);
            sheet.setColumnWidth(i, widths[i] * 256);
        }
        sheet.createFreezePane(0, 1);
    }

    private static String nature(SealedDocument.Day d, boolean holiday) {
        if (d != null && d.workHalfDays() == 2) return "Travaillé";
        if (d != null && d.workHalfDays() == 1) return d.absenceHalfDays() > 0 ? "Demi-journée + absence" : "Demi-journée";
        if (d != null && d.absenceHalfDays() > 0) return "Absence";
        if (holiday) return "Férié";
        return "Non travaillé";
    }

    private static void detail(XSSFWorkbook book, Styles st, List<SealedDocument> docs, boolean withFreelancer) {
        Sheet sheet = book.createSheet("Détail jours");
        String[] titles = withFreelancer
                ? new String[] {"Date", "Jour", "Freelance", "Nature", "Jours", "H. sup.", "Astreinte", "Mission", "Bon de commande"}
                : new String[] {"Date", "Jour", "Nature", "Jours", "H. sup.", "Astreinte", "Mission", "Bon de commande"};
        int[] widths = withFreelancer ? new int[] {12, 11, 22, 22, 8, 9, 10, 24, 18} : new int[] {12, 11, 22, 8, 9, 10, 24, 18};
        header(sheet, st, titles, widths);
        int r = 1;
        for (SealedDocument doc : docs) {
            Map<LocalDate, SealedDocument.Day> byDate = new HashMap<>();
            for (SealedDocument.Day d : doc.days()) byDate.put(d.date(), d);
            Set<LocalDate> holidays = new HashSet<>();
            for (SealedDocument.HolidayLabel h : doc.holidays()) holidays.add(h.date());
            YearMonth ym = YearMonth.of(doc.year(), doc.month1());
            for (int i = 1; i <= ym.lengthOfMonth(); i++) {
                LocalDate date = ym.atDay(i);
                SealedDocument.Day d = byDate.get(date);
                boolean weekend = date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
                if (weekend && !(d != null && d.workHalfDays() + d.absenceHalfDays() > 0)) continue;
                Row row = sheet.createRow(r++);
                int c = 0;
                var dateCell = row.createCell(c++);
                dateCell.setCellValue(date);
                dateCell.setCellStyle(st.date);
                row.createCell(c++).setCellValue(WEEKDAYS[date.getDayOfWeek().getValue() - 1]);
                if (withFreelancer) row.createCell(c++).setCellValue(Fr.safeCell(doc.freelancerName()));
                row.createCell(c++).setCellValue(nature(d, holidays.contains(date)));
                var days = row.createCell(c++);
                days.setCellValue(d != null ? d.workHalfDays() / 2.0 : 0);
                days.setCellStyle(st.oneDecimal);
                row.createCell(c++).setCellValue(d != null && d.workHalfDays() > 0 ? d.overtimeHours() : 0);
                row.createCell(c++).setCellValue(d != null && d.onCall() && d.absenceHalfDays() < 2 ? "Oui" : "");
                row.createCell(c++).setCellValue(Fr.safeCell(doc.missionName()));
                row.createCell(c).setCellValue(Fr.safeCell(doc.poNumber()));
            }
        }
    }

    private static void summary(XSSFWorkbook book, Styles st, List<SealedDocument> docs) {
        Sheet sheet = book.createSheet("Synthèse");
        header(sheet, st, new String[] {"Freelance", "Mission", "PO", "Mois", "TJM", "Jours", "H. sup.", "Astreintes",
                "Montant HT", "Devise", "Statut", "Code d'authenticité"}, new int[] {22, 24, 16, 10, 11, 8, 9, 11, 14, 8, 12, 26});
        int r = 1;
        for (SealedDocument doc : docs) {
            Row row = sheet.createRow(r++);
            row.createCell(0).setCellValue(Fr.safeCell(doc.freelancerName()));
            row.createCell(1).setCellValue(Fr.safeCell(doc.missionName()));
            row.createCell(2).setCellValue(Fr.safeCell(doc.poNumber()));
            var month = row.createCell(3);
            month.setCellValue(LocalDate.of(doc.year(), doc.month1(), 1));
            month.setCellStyle(st.monthYear);
            var rate = row.createCell(4);
            rate.setCellValue(doc.rates().dailyRateCents() / 100.0);
            rate.setCellStyle(st.money(doc.currency(), false));
            var days = row.createCell(5);
            days.setCellValue(doc.totals().workHalfDays() / 2.0);
            days.setCellStyle(st.oneDecimal);
            row.createCell(6).setCellValue(doc.totals().overtimeHours());
            row.createCell(7).setCellValue(doc.totals().onCall());
            var amount = row.createCell(8);
            amount.setCellValue(doc.totals().amountCents() / 100.0);
            amount.setCellStyle(st.money(doc.currency(), false));
            row.createCell(9).setCellValue(Fr.safeCell(doc.currency()));
            row.createCell(10).setCellValue(STATUS.getOrDefault(doc.status(), doc.status()));
            row.createCell(11).setCellValue(Fr.safeCell(doc.authCode() != null ? doc.authCode() : ""));
        }
        // Total seulement si tous les CRA sont dans la même devise (pas d'addition de devises).
        if (docs.size() > 1 && docs.stream().map(SealedDocument::currency).distinct().count() == 1) {
            Row total = sheet.createRow(r);
            var label = total.createCell(0);
            label.setCellValue("Total");
            label.setCellStyle(st.bold);
            var days = total.createCell(5);
            days.setCellValue(docs.stream().mapToInt(d -> d.totals().workHalfDays()).sum() / 2.0);
            days.setCellStyle(st.format("0.0", true));
            var amount = total.createCell(8);
            amount.setCellValue(docs.stream().mapToLong(d -> d.totals().amountCents()).sum() / 100.0);
            amount.setCellStyle(st.money(docs.get(0).currency(), true));
        }
    }
}
