package com.freelancehub.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.platform.FileStorage;
import com.freelancehub.shared.Ids;
import com.freelancehub.shared.Role;
import com.freelancehub.support.ApiTest;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

/** Critères de sortie E5 : une page, Code 128 décodé = code d'authenticité, formules neutralisées, périmètre, limites. */
class DocumentsIT extends ApiTest {

    /** Mois de 31 jours passé : le plus chargé possible (tous les jours saisis, week-ends en dérogation). */
    static final YearMonth MONTH = longMonth();

    @Autowired FileStorage storage;

    String manager, otherManager, finance, freelanceUser, freelancer, po;

    static YearMonth longMonth() {
        YearMonth m = YearMonth.from(BusinessCalendar.today()).minusMonths(2);
        while (m.lengthOfMonth() < 31) m = m.minusMonths(1);
        return m;
    }

    @BeforeEach
    void setUp() throws Exception {
        manager = userWith(Role.MANAGER, "Mehdi Tazi");
        otherManager = userWith(Role.MANAGER, "Salma Berrada");
        finance = userWith(Role.FINANCE, "Youssef Kettani");
        freelanceUser = userWith(Role.FREELANCE, "=1+1 Zoé L'Hôte");
        freelancer = fx.freelancer(freelanceUser);
        String start = MONTH.minusMonths(6).atDay(1).toString(), end = MONTH.plusMonths(6).atEndOfMonth().toString();
        String mission = fx.mission("Refonte SI Achats", manager, "MA", start, end);
        po = fx.purchaseOrder(mission, "PO-" + Ids.newId().substring(28), 400, start, end);
        fx.contract(freelancer, mission, 65000, start, end);
        String key = FileStorage.newKey("signatures", "png");
        storage.put(key, signaturePng());
        jdbc.sql("INSERT INTO \"Signature\" (id, \"freelancerId\", \"fileKey\", \"mimeType\") VALUES (:id, :f, :k, 'image/png')")
                .param("id", Ids.newId()).param("f", freelancer).param("k", key).update();
    }

    private static byte[] signaturePng() throws Exception {
        BufferedImage img = new BufferedImage(300, 100, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.BLUE);
        g.drawLine(10, 80, 290, 20);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    /** Brouillon complet (tous les jours du mois, week-ends avec motif), puis soumission. */
    private String submitFullMonth() throws Exception {
        List<String> items = new ArrayList<>();
        for (LocalDate d = MONTH.atDay(1); !d.isAfter(MONTH.atEndOfMonth()); d = d.plusDays(1)) {
            boolean weekend = BusinessCalendar.isWeekend(d);
            items.add("{\"date\":\"" + d + "\",\"workHalfDays\":2,\"absenceHalfDays\":0,\"half\":null,\"overtimeHours\":"
                    + (weekend ? 2 : 0) + ",\"onCall\":" + weekend + ",\"comment\":null,\"exceptionReason\":"
                    + (weekend ? "\"Mise en production\"" : "null") + "}");
        }
        String draft = "{\"poId\":\"" + po + "\",\"month\":\"" + MONTH + "\",\"version\":null,\"days\":[" + String.join(",", items) + "]}";
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft)).andExpect(status().isOk());
        mvc.perform(json(freelanceUser, post("/api/timesheets/submit"), "{\"poId\":\"" + po + "\",\"month\":\"" + MONTH + "\",\"version\":1}"))
                .andExpect(status().isOk());
        return jdbc.sql("SELECT id FROM \"Timesheet\" WHERE \"freelancerId\" = :f").param("f", freelancer).query(String.class).single();
    }

    private String code(String id) {
        return jdbc.sql("SELECT \"authCode\" FROM \"Timesheet\" WHERE id = :id").param("id", id).query(String.class).single();
    }

    private static String decodeBarcode(byte[] pdfBytes) throws Exception {
        try (PDDocument pdf = Loader.loadPDF(pdfBytes)) {
            BufferedImage page = new PDFRenderer(pdf).renderImageWithDPI(0, 300);
            var source = new BufferedImageLuminanceSource(page.getSubimage(0, page.getHeight() * 3 / 4, page.getWidth() / 2, page.getHeight() / 4));
            return new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(source)),
                    Map.of(DecodeHintType.TRY_HARDER, true)).getText();
        }
    }

    @Test
    void pdf_is_one_a4_page_with_a_real_code128_of_the_authenticity_code() throws Exception {
        String id = submitFullMonth();
        MvcResult res = mvc.perform(as(freelanceUser, get("/api/documents/timesheets/" + id + ".pdf")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("inline; filename=\"CRA-" + MONTH + "-1-1-Zoe-L-Hote.pdf")))
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();
        byte[] body = res.getResponse().getContentAsByteArray();
        // Même contrôle que le parcours e2e : un seul dictionnaire de page lisible dans le fichier.
        assertThat(java.util.regex.Pattern.compile("/Type /Page\\b").matcher(new String(body, java.nio.charset.StandardCharsets.ISO_8859_1)).results().count())
                .isEqualTo(1);
        try (PDDocument pdf = Loader.loadPDF(body)) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(1);
            assertThat(pdf.getPage(0).getMediaBox().getWidth()).isEqualTo(595.28f, org.assertj.core.data.Offset.offset(0.01f));
            String text = new PDFTextStripper().getText(pdf);
            assertThat(text).contains("PROVISOIRE").contains(code(id)).contains("Mise en production".isEmpty() ? "" : "Travaillé (dérogation)");
        }
        assertThat(decodeBarcode(body)).isEqualTo(code(id));
        assertThat(fx.audits("Timesheet", id, "PDF_DOWNLOAD")).isEqualTo(1);
        mvc.perform(as(freelanceUser, get("/api/documents/timesheets/" + id + ".pdf?download")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment;")));
    }

    @Test
    void validated_pdf_carries_the_new_code_and_the_stamp() throws Exception {
        String id = submitFullMonth();
        mvc.perform(json(manager, post("/api/timesheets/" + id + "/decision"), "{\"kind\":\"VALIDATE\"}").header("If-Match", "\"2\""))
                .andExpect(status().isOk());
        byte[] body = mvc.perform(as(manager, get("/api/documents/timesheets/" + id + ".pdf"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (PDDocument pdf = Loader.loadPDF(body)) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(1);
            assertThat(new PDFTextStripper().getText(pdf)).contains("VALIDÉ").contains("par Mehdi Tazi").doesNotContain("PROVISOIRE");
        }
        assertThat(decodeBarcode(body)).isEqualTo(code(id));
    }

    @Test
    void scope_roles_and_rate_limits() throws Exception {
        String id = submitFullMonth();
        mvc.perform(get("/api/documents/timesheets/" + id + ".pdf")).andExpect(status().isUnauthorized());
        mvc.perform(as(otherManager, get("/api/documents/timesheets/" + id + ".pdf"))).andExpect(status().isNotFound());
        mvc.perform(as(otherManager, get("/api/documents/timesheets/" + id + ".xlsx"))).andExpect(status().isNotFound());
        mvc.perform(as(manager, get("/api/documents/timesheets/unknown-id.pdf"))).andExpect(status().isNotFound());
        mvc.perform(as(freelanceUser, get("/api/documents/monthly?month=" + MONTH))).andExpect(status().isForbidden());
        mvc.perform(as(finance, get("/api/documents/monthly?month=2026-13"))).andExpect(status().isBadRequest());

        // Fenêtre courante de la limite « pdf » déjà pleine (60 / 10 min) → 429 + Retry-After.
        long windowMs = 600_000;
        Instant window = Instant.ofEpochMilli(System.currentTimeMillis() / windowMs * windowMs);
        jdbc.sql("INSERT INTO \"RateLimit\" (key, \"windowStart\", count) VALUES (:k, :w, 60) ON CONFLICT (key, \"windowStart\") DO UPDATE SET count = 60")
                .param("k", "pdf:" + manager).param("w", Timestamp.from(window)).update();
        mvc.perform(as(manager, get("/api/documents/timesheets/" + id + ".pdf"))).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.type").value("/problems/rate-limited"));
    }

    @Test
    void excel_is_typed_frozen_and_formula_safe() throws Exception {
        String id = submitFullMonth();
        byte[] body = mvc.perform(as(freelanceUser, get("/api/documents/timesheets/" + id + ".xlsx")))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment;")))
                .andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(body))) {
            assertThat(book.getSheetName(0)).isEqualTo("Détail jours");
            assertThat(book.getSheetName(1)).isEqualTo("Synthèse");
            Sheet summary = book.getSheet("Synthèse");
            assertThat(summary.getPaneInformation().isFreezePane()).isTrue();
            assertThat(summary.getRow(1).getCell(0).getStringCellValue()).isEqualTo("'=1+1 Zoé L'Hôte");
            assertThat(summary.getRow(1).getCell(4).getNumericCellValue()).isEqualTo(650.0);
            assertThat(summary.getRow(1).getCell(11).getStringCellValue()).isEqualTo(code(id));
            Sheet detail = book.getSheet("Détail jours");
            assertThat(detail.getLastRowNum()).isEqualTo(31);
            assertThat(detail.getRow(1).getCell(0).getLocalDateTimeCellValue().toLocalDate()).isEqualTo(MONTH.atDay(1));
        }
        assertThat(fx.audits("Timesheet", id, "XLSX_DOWNLOAD")).isEqualTo(1);

        byte[] monthly = mvc.perform(as(finance, get("/api/documents/monthly?month=" + MONTH))).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"CRA-" + MONTH.getYear() + "-"
                        + String.format("%02d", MONTH.getMonthValue()) + "-export.xlsx\""))
                .andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(monthly))) {
            assertThat(book.getSheetName(0)).isEqualTo("Synthèse");
            assertThat(book.getSheet("Détail jours").getRow(0).getCell(2).getStringCellValue()).isEqualTo("Freelance");
        }
        assertThat(fx.audits("Export", MONTH.toString(), "MONTHLY_XLSX")).isEqualTo(1);
    }

    @Test
    void public_verification_current_superseded_unknown_and_invalid() throws Exception {
        String id = submitFullMonth();
        String provisional = code(id);
        mvc.perform(get("/api/verify/" + provisional.toLowerCase() + " ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("current")).andExpect(jsonPath("$.intact").value(true))
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.freelancerName").value("=1+1 Zoé L'Hôte"))
                .andExpect(jsonPath("$.id").doesNotExist()).andExpect(jsonPath("$.email").doesNotExist());
        mvc.perform(json(manager, post("/api/timesheets/" + id + "/decision"), "{\"kind\":\"VALIDATE\"}").header("If-Match", "\"2\""))
                .andExpect(status().isOk());
        mvc.perform(get("/api/verify/" + provisional)).andExpect(status().isOk()).andExpect(jsonPath("$.kind").value("superseded"));
        mvc.perform(get("/api/verify/" + code(id))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VALIDATED")).andExpect(jsonPath("$.validatedAt").exists());
        mvc.perform(get("/api/verify/CRA-0101-0000-0000000000")).andExpect(status().isNotFound());
        mvc.perform(get("/api/verify/not-a-code")).andExpect(status().isNotFound());

        // Limite « verify » par adresse IP transmise par Next.js (30 / min).
        for (int i = 0; i < 30; i++) mvc.perform(get("/api/verify/x").header("X-Client-IP", "203.0.113.9"));
        mvc.perform(get("/api/verify/x").header("X-Client-IP", "203.0.113.9")).andExpect(status().isTooManyRequests());
        mvc.perform(get("/api/verify/x").header("X-Client-IP", "203.0.113.10")).andExpect(status().isNotFound());
    }
}
