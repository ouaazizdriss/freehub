package com.freelancehub.documents.internal;

import com.freelancehub.documents.internal.Canvas.Align;
import com.freelancehub.platform.FileStorage;
import com.freelancehub.timesheet.SealedDocument;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * PDF officiel du CRA — une seule page A4, polices standard. Portage ligne à ligne de
 * {@code renderTimesheetPdf()} ({@code src/lib/documents/pdf.ts}) : filigrane et bandeau provisoires,
 * métadonnées, jours sur deux colonnes (interligne réduit plutôt que pagination), totaux, signatures, Code 128.
 */
@Component
class TimesheetPdf {

    private static final String PURPLE = "#6F259F", PURPLE_DEEP = "#4E1A73", TINT = "#F8E7F9", SOFT = "#FBF8FC",
            INK = "#1A1A2E", MUTED = "#6E6680", LINE = "#EFE9F3", WARN_BG = "#FEF0D8", WARN_LINE = "#E0B45C",
            WARN_INK = "#8A6212", OK_BG = "#F1FAF5", OK_INK = "#1E6B4C", DASHED = "#D9CEE2";
    private static final float W = 595.28f, H = 841.89f, MX = 40, MY = 36;
    private static final String[] WEEKDAYS = {"Lun", "Mar", "Mer", "Jeu", "Ven", "Sam", "Dim"};

    private final FileStorage storage;
    private final String appUrl;

    TimesheetPdf(FileStorage storage, @Value("${freelancehub.app-url:http://localhost:3000}") String appUrl) {
        this.storage = storage;
        this.appUrl = appUrl.replaceAll("/+$", "");
    }

    record Row(String label, String nature, String days, String ot, String onCall) {}

    static List<Row> dayRows(SealedDocument doc) {
        Map<LocalDate, SealedDocument.Day> byDate = new HashMap<>();
        for (SealedDocument.Day d : doc.days()) byDate.put(d.date(), d);
        Map<LocalDate, String> holidays = new HashMap<>();
        for (SealedDocument.HolidayLabel h : doc.holidays()) holidays.put(h.date(), h.label());
        List<Row> rows = new ArrayList<>();
        YearMonth ym = YearMonth.of(doc.year(), doc.month1());
        for (int i = 1; i <= ym.lengthOfMonth(); i++) {
            LocalDate date = ym.atDay(i);
            SealedDocument.Day d = byDate.get(date);
            boolean weekend = date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
            if (weekend && !(d != null && d.workHalfDays() + d.absenceHalfDays() > 0)) continue;
            String holiday = holidays.get(date);
            String nature = "Non travaillé";
            if (d != null && d.workHalfDays() == 2) nature = holiday != null || weekend ? "Travaillé (dérogation)" : "Travaillé";
            else if (d != null && d.workHalfDays() == 1)
                nature = "Demi-journée (" + ("PM".equals(d.half()) ? "après-midi" : "matin") + ")" + (d.absenceHalfDays() > 0 ? " + absence" : "");
            else if (d != null && d.absenceHalfDays() > 0) nature = "Absence";
            else if (holiday != null) nature = "Férié — " + holiday;
            rows.add(new Row(WEEKDAYS[date.getDayOfWeek().getValue() - 1] + " " + String.format("%02d/%02d", i, doc.month1()),
                    nature,
                    d != null && d.workHalfDays() > 0 ? Fr.days(d.workHalfDays()) : "",
                    d != null && d.workHalfDays() > 0 && d.overtimeHours() > 0 ? Integer.toString(d.overtimeHours()) : "",
                    d != null && d.onCall() && d.absenceHalfDays() < 2 ? "Oui" : ""));
        }
        return rows;
    }

    byte[] render(SealedDocument doc) {
        try (PDDocument pdf = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(W, H));
            pdf.addPage(page);
            PDDocumentInformation info = pdf.getDocumentInformation();
            info.setTitle(Fr.t("CRA " + Fr.month(doc.year(), doc.month1()) + " — " + doc.freelancerName()));
            info.setAuthor("Freelance Hub");
            Optional<byte[]> signature = doc.signatureKey() == null || !FileStorage.isKey(doc.signatureKey())
                    ? Optional.empty() : storage.get(doc.signatureKey());
            PDImageXObject signatureImage = null;
            if (signature.isPresent()) {
                try {
                    signatureImage = PDImageXObject.createFromByteArray(pdf, signature.get(), "signature");
                } catch (IOException | IllegalArgumentException e) {
                    signatureImage = null; // fichier illisible : « signature non disponible »
                }
            }
            PDImageXObject barcode = doc.authCode() == null ? null
                    : LosslessFactory.createFromImage(pdf, Barcode.code128(doc.authCode()));
            try (PDPageContentStream cs = new PDPageContentStream(pdf, page)) {
                draw(new Canvas(cs, H), doc, signatureImage, barcode);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            // Sans flux d'objets (comme pdfkit) : dictionnaires lisibles par les outils et contrôles existants.
            pdf.save(out, org.apache.pdfbox.pdfwriter.compress.CompressParameters.NO_COMPRESSION);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void draw(Canvas c, SealedDocument doc, PDImageXObject signature, PDImageXObject barcode) {
        boolean validated = "VALIDATED".equals(doc.status());
        float x0 = MX, width = W - MX * 2, y = MY;
        String month = Fr.t(Fr.month(doc.year(), doc.month1()));

        // Filigrane provisoire
        if (!validated) {
            c.font(Canvas.HELVETICA_BOLD, 96).color(PURPLE);
            c.watermark("DRAFT".equals(doc.status()) || "REJECTED".equals(doc.status()) ? "BROUILLON" : "PROVISOIRE", W, 35, 0.06f);
        }

        // En-tête
        c.font(Canvas.HELVETICA_BOLD, 15).color(INK).text("Compte rendu d'activité", x0, y);
        c.font(Canvas.HELVETICA, 9).color(MUTED).text(Character.toUpperCase(month.charAt(0)) + month.substring(1), x0, y + 19);
        c.font(Canvas.HELVETICA_BOLD, 9.5f).color(INK).text("Freelance Hub", x0, y, width, Align.RIGHT);
        c.font(Canvas.COURIER, 8).color(MUTED).text(doc.authCode() != null ? doc.authCode() : "Non soumis — sans code", x0, y + 13, width, Align.RIGHT);
        y += 34;
        c.line(x0, y, x0 + width, y, PURPLE, 2);
        y += 10;

        // Bandeau de statut
        if (!validated) {
            String text = "SUBMITTED".equals(doc.status()) ? "Document provisoire — en attente de validation manager"
                    : "Brouillon — document non soumis";
            c.fillRect(x0, y, width, 20, WARN_BG);
            c.strokeRect(x0, y, width, 20, WARN_LINE, 1, new float[] {3, 2});
            c.font(Canvas.HELVETICA_BOLD, 8.5f).color(WARN_INK).spacing(1.2f).text(text.toUpperCase(java.util.Locale.ROOT), x0, y + 6.5f, width, Align.CENTER);
            y += 28;
        }

        // Métadonnées
        String[][] meta = {
                {"Freelance", doc.freelancerName() + (doc.company() != null ? " (" + doc.company() + ")" : "")},
                {"Mission", doc.missionName()},
                {"Bon de commande", doc.poNumber()},
                {"TJM", Fr.t(Fr.money(doc.rates().dailyRateCents(), doc.currency()))},
                {"Période", month}};
        float colW = width / meta.length;
        for (int i = 0; i < meta.length; i++) {
            c.font(Canvas.HELVETICA, 7).color(MUTED).spacing(0.6f).text(meta[i][0].toUpperCase(java.util.Locale.ROOT), x0 + i * colW, y);
            c.font(Canvas.HELVETICA_BOLD, 9).color(INK);
            c.text(c.fit(meta[i][1], colW - 6), x0 + i * colW, y + 10);
        }
        y += 30;

        // Jours sur deux colonnes
        List<Row> rows = dayRows(doc);
        int half = (rows.size() + 1) / 2;
        float gap = 16, tableW = (width - gap) / 2;
        float rowH = half > 14 ? 12 : 13.5f;
        float bottomLeft = table(c, rows.subList(0, half), x0, y, tableW, rowH);
        float bottomRight = table(c, rows.subList(half, rows.size()), x0 + tableW + gap, y, tableW, rowH);
        y = Math.max(bottomLeft, bottomRight) + 12;

        // Totaux
        float totalsW = 270, tx = x0 + width - totalsW;
        String cur = doc.currency();
        String[][] lines = {
                {"Jours travaillés", Fr.t(Fr.days(doc.totals().workHalfDays())) + " j × " + Fr.t(Fr.money(doc.rates().dailyRateCents(), cur))},
                {"Heures supplémentaires", doc.totals().overtimeHours() + " h × " + Fr.t(Fr.money(doc.rates().overtimeHourlyRateCents(), cur))},
                {"Astreintes", doc.totals().onCall() + " × " + Fr.t(Fr.money(doc.rates().onCallRateCents(), cur))}};
        float boxH = 16 + lines.length * 14 + 24;
        c.fillRoundedRect(tx, y, totalsW, boxH, 6, SOFT);
        float ly = y + 10;
        for (String[] l : lines) {
            c.font(Canvas.HELVETICA, 8.5f).color(MUTED).text(l[0], tx + 12, ly);
            c.font(Canvas.HELVETICA_BOLD, 8.5f).color(INK).text(l[1], tx + 12, ly, totalsW - 24, Align.RIGHT);
            ly += 14;
        }
        c.line(tx + 12, ly + 2, tx + totalsW - 12, ly + 2, DASHED, 0.8f);
        c.font(Canvas.HELVETICA_BOLD, 11).color(PURPLE_DEEP).text("Total à facturer HT", tx + 12, ly + 9);
        c.text(Fr.t(Fr.money(doc.totals().amountCents(), cur)), tx + 12, ly + 9, totalsW - 24, Align.RIGHT);

        // Pied : code-barres et mention de vérification
        float footerY = H - MY - 52;
        if (barcode != null) {
            c.image(barcode, x0, footerY, 210, 38, false);
            c.font(Canvas.COURIER_BOLD, 8).color(INK).spacing(1.2f).text(doc.authCode(), x0, footerY + 42);
            c.font(Canvas.HELVETICA, 7.5f).color(MUTED);
            c.paragraph(Fr.t("Authenticité : scannez le code-barres ou saisissez la référence sur " + appUrl + "/verify. "
                    + "Le code change si le document est modifié ou si son statut de validation évolue ; il ne se vérifie plus après une demande de correction."),
                    x0 + 230, footerY + 4, width - 230);
        } else {
            c.font(Canvas.HELVETICA, 7.5f).color(MUTED);
            c.paragraph(Fr.t("Document non soumis : aucun code d'authenticité. Seul le PDF d'un CRA soumis ou validé fait foi."),
                    x0, footerY + 20, width);
        }

        // Signatures, au-dessus du pied de page
        float sigH = 104, sigY = footerY - sigH - 34, sigW = (width - 20) / 2;
        c.font(Canvas.HELVETICA_BOLD, 8).color(MUTED).spacing(1).text("LE PRESTATAIRE", x0, sigY);
        c.font(Canvas.HELVETICA_BOLD, 8).color(MUTED).spacing(1).text("LE MANAGER", x0 + sigW + 20, sigY);
        float boxY = sigY + 13;
        c.strokeRoundedRect(x0, boxY, sigW, sigH, 6, LINE, 1, null);
        if (signature != null) c.image(signature, x0 + 10, boxY + 8, sigW - 20, sigH - 30, true);
        boolean frozen = "SUBMITTED".equals(doc.status()) || validated;
        String caption = !frozen ? "non signé (brouillon)" : signature != null ? "signé à la soumission" : "signature non disponible";
        c.font(Canvas.HELVETICA, 7.5f).color(MUTED);
        c.text(c.fit(doc.freelancerName() + " — " + caption, sigW - 20), x0 + 10, boxY + sigH - 16, sigW - 20, Align.CENTER);

        float mx = x0 + sigW + 20;
        if (validated) {
            c.fillRoundedRect(mx, boxY, sigW, sigH, 6, OK_BG);
            c.strokeRoundedRect(mx, boxY, sigW, sigH, 6, OK_INK, 1.2f, null);
            c.font(Canvas.HELVETICA_BOLD, 15).color(OK_INK).spacing(2).text("VALIDÉ", mx, boxY + 30, sigW, Align.CENTER);
            String when = doc.validatedAt() != null ? Fr.stamp(doc.validatedAt()) : "";
            String by = doc.validatedByName() != null ? doc.validatedByName() : doc.managerName();
            c.font(Canvas.HELVETICA, 7.5f).color(OK_INK);
            c.text(c.fit("Validé le " + when + " par " + by, sigW - 16), mx + 8, boxY + 58, sigW - 16, Align.CENTER);
            c.text("Signature électronique Freelance Hub", mx + 8, boxY + 70, sigW - 16, Align.CENTER);
        } else {
            c.strokeRoundedRect(mx, boxY, sigW, sigH, 6, DASHED, 1, new float[] {4, 3});
            c.font(Canvas.HELVETICA, 8).color(MUTED).text("En attente de validation", mx, boxY + sigH / 2 - 4, sigW, Align.CENTER);
        }
    }

    private static float table(Canvas c, List<Row> list, float tx, float y, float tableW, float rowH) {
        String[] titles = {"Date", "Nature", "J.", "HS", "Ast."};
        float[] widths = {0.22f, 0.5f, 0.09f, 0.09f, 0.1f};
        boolean[] right = {false, false, true, true, true};
        float ty = y;
        c.fillRect(tx, ty, tableW, 14, TINT);
        float cx = tx;
        for (int i = 0; i < titles.length; i++) {
            c.font(Canvas.HELVETICA_BOLD, 7).color(PURPLE)
                    .text(titles[i], cx + 4, ty + 4, widths[i] * tableW - 8, right[i] ? Align.RIGHT : Align.LEFT);
            cx += widths[i] * tableW;
        }
        ty += 14;
        for (Row r : list) {
            cx = tx;
            String[] values = {r.label(), r.nature(), r.days(), r.ot(), r.onCall()};
            for (int i = 0; i < values.length; i++) {
                float w = widths[i] * tableW - 8;
                c.font(i == 0 ? Canvas.HELVETICA_BOLD : Canvas.HELVETICA, 7.8f).color(INK);
                String fitted = c.fit(values[i], w);
                float dx = right[i] ? w - c.width(fitted) : 0;
                c.text(fitted, cx + 4 + dx, ty + 3);
                cx += widths[i] * tableW;
            }
            ty += rowH;
            c.line(tx, ty, tx + tableW, ty, LINE, 0.5f);
        }
        return ty;
    }
}
