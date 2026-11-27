package com.freelancehub.timesheet;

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
import com.freelancehub.timesheet.internal.sealing.AuthCodes;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** E4 : brouillon, rejeu idempotent, verrou optimiste, soumission scellée, décisions, périmètre, vérification. */
class TimesheetIT extends ApiTest {

    @Autowired FileStorage storage;
    @Autowired SealedTimesheets sealed;

    static final YearMonth MONTH = YearMonth.from(BusinessCalendar.today()).minusMonths(2);
    String manager, otherManager, admin, finance, freelanceUser, freelancer, mission, po, contract;

    @BeforeEach
    void setUp() {
        manager = userWith(Role.MANAGER, "Mehdi Tazi");
        otherManager = userWith(Role.MANAGER, "Salma Berrada");
        admin = userWith(Role.ADMIN, "Inès Lahlou");
        finance = userWith(Role.FINANCE, "Youssef Kettani");
        freelanceUser = userWith(Role.FREELANCE, "Camille Rey");
        freelancer = fx.freelancer(freelanceUser);
        String start = MONTH.minusMonths(6).atDay(1).toString(), end = MONTH.plusMonths(6).atEndOfMonth().toString();
        mission = fx.mission("Refonte SI", manager, "MA", start, end);
        po = fx.purchaseOrder(mission, "PO-" + Ids.newId().substring(28), 200, start, end);
        contract = fx.contract(freelancer, mission, 65000, start, end);
        String key = FileStorage.newKey("signatures", "png");
        storage.put(key, new byte[] {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3});
        jdbc.sql("INSERT INTO \"Signature\" (id, \"freelancerId\", \"fileKey\", \"mimeType\") VALUES (:id, :f, :k, 'image/png')")
                .param("id", Ids.newId()).param("f", freelancer).param("k", key).update();
    }

    private String daysJson(List<LocalDate> dates, String extra) {
        List<String> items = new ArrayList<>();
        for (LocalDate d : dates)
            items.add("{\"date\":\"" + d + "\",\"workHalfDays\":2,\"absenceHalfDays\":0,\"half\":null,\"overtimeHours\":0,"
                    + "\"onCall\":false,\"comment\":null,\"exceptionReason\":null}");
        if (extra != null) items.add(extra);
        return "[" + String.join(",", items) + "]";
    }

    private List<LocalDate> workingDays() {
        return BusinessCalendar.workingDays(MONTH, java.util.Set.of());
    }

    private String draft(Integer version, String days) {
        return "{\"poId\":\"" + po + "\",\"month\":\"" + MONTH + "\",\"version\":" + version + ",\"days\":" + days + "}";
    }

    private String timesheetId() {
        return jdbc.sql("SELECT id FROM \"Timesheet\" WHERE \"freelancerId\" = :f").param("f", freelancer).query(String.class).single();
    }

    private String fullDraftAndSubmit() throws Exception {
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft(null, daysJson(workingDays(), null))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        mvc.perform(json(freelanceUser, post("/api/timesheets/submit"), "{\"poId\":\"" + po + "\",\"month\":\"" + MONTH + "\",\"version\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.notice.managerName").value("Mehdi Tazi"));
        return timesheetId();
    }

    @Test
    void draft_is_created_on_first_save_and_replayed_idempotently() throws Exception {
        String two = daysJson(workingDays().subList(0, 2), null);
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft(null, "[]")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").doesNotExist());
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft(null, two)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1)).andExpect(header().string("ETag", "\"1\""));
        String id = timesheetId();
        assertThat(fx.audits("Timesheet", id, "CREATE")).isEqualTo(1);
        // Même contenu renvoyé avec l'ancienne version (réponse perdue) : pas un conflit.
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft(0, two))).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        // Contenu différent avec une version périmée : 412 ; version absente alors que le CRA existe : 412.
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft(0, "[]"))).andExpect(status().isPreconditionFailed());
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft(null, two))).andExpect(status().isPreconditionFailed());
        // Routes par identifiant : If-Match obligatoire.
        mvc.perform(json(freelanceUser, put("/api/timesheets/" + id + "/days"), "{\"days\":" + two + "}"))
                .andExpect(status().isPreconditionRequired());
        mvc.perform(json(freelanceUser, put("/api/timesheets/" + id + "/days"), "{\"days\":" + two + "}").header("If-Match", "\"1\""))
                .andExpect(status().isOk()).andExpect(header().string("ETag", "\"2\""));
        int total = jdbc.sql("SELECT \"totalAmountCents\" FROM \"Timesheet\" WHERE id = :id").param("id", id).query(Integer.class).single();
        assertThat(total).isEqualTo(2 * 65000);
    }

    @Test
    void hard_issues_and_invalid_input_block_the_draft() throws Exception {
        LocalDate d = workingDays().getFirst();
        String bad = "{\"date\":\"" + d + "\",\"workHalfDays\":0,\"absenceHalfDays\":0,\"half\":null,\"overtimeHours\":2,"
                + "\"onCall\":false,\"comment\":null,\"exceptionReason\":null}";
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft(null, "[" + bad + "]")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.type").value("/problems/timesheet-invalid"))
                .andExpect(jsonPath("$.issues[0].code").value("OVERTIME_WITHOUT_WORK"));
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft(null, "[" + bad.replace("\"overtimeHours\":2", "\"overtimeHours\":99") + "]")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.issues").isEmpty());
        // BC d'un autre freelance ou mois sans imputation : 404.
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft(null, "[]").replace(po, "inconnu"))).andExpect(status().isNotFound());
        mvc.perform(json(manager, put("/api/timesheets/draft"), draft(null, "[]"))).andExpect(status().isForbidden());
    }

    @Test
    void submission_freezes_seals_and_locks_then_manager_validates() throws Exception {
        String id = fullDraftAndSubmit();
        String code = jdbc.sql("SELECT \"authCode\" FROM \"Timesheet\" WHERE id = :id").param("id", id).query(String.class).single();
        assertThat(code).matches(AuthCodes.PATTERN);
        assertThat(fx.audits("Timesheet", id, "SUBMIT")).isEqualTo(1);
        assertThat(jdbc.sql("SELECT \"dailyRateCents\" FROM \"Timesheet\" WHERE id = :id").param("id", id).query(Integer.class).single())
                .isEqualTo(65000);
        // Verrouillé : plus de saisie.
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft(2, "[]"))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("/problems/timesheet-locked"));

        // Périmètre : autre manager → 404 ; Finance ne décide pas → 403 ; le freelance ne voit pas la file.
        mvc.perform(as(otherManager, get("/api/timesheets/" + id + "/review"))).andExpect(status().isNotFound());
        mvc.perform(json(otherManager, post("/api/timesheets/" + id + "/decision"), "{\"kind\":\"VALIDATE\"}").header("If-Match", "\"2\""))
                .andExpect(status().isNotFound());
        mvc.perform(json(finance, post("/api/timesheets/" + id + "/decision"), "{\"kind\":\"VALIDATE\"}").header("If-Match", "\"2\""))
                .andExpect(status().isForbidden());
        mvc.perform(as(freelanceUser, get("/api/timesheets/queue"))).andExpect(status().isForbidden());

        mvc.perform(as(manager, get("/api/timesheets/" + id + "/review"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.points[?(@.code == 'PO_OK')]").exists())
                .andExpect(jsonPath("$.history[0].action").value("SUBMIT"));
        mvc.perform(as(manager, get("/api/timesheets/queue/counts"))).andExpect(jsonPath("$.SUBMITTED").value(1));
        mvc.perform(as(manager, get("/api/timesheets/pending-count"))).andExpect(jsonPath("$.count").value(1));
        mvc.perform(json(manager, post("/api/timesheets/" + id + "/decision"), "{\"kind\":\"VALIDATE\"}").header("If-Match", "\"1\""))
                .andExpect(status().isPreconditionFailed());
        mvc.perform(json(manager, post("/api/timesheets/" + id + "/decision"), "{\"kind\":\"VALIDATE\"}").header("If-Match", "\"2\""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.notice.decidedBy").value("Mehdi Tazi"));
        assertThat(fx.audits("Timesheet", id, "VALIDATE")).isEqualTo(1);

        // Nouveau code après validation ; le code provisoire est reconnu comme « remplacé ».
        String validated = jdbc.sql("SELECT \"authCode\" FROM \"Timesheet\" WHERE id = :id").param("id", id).query(String.class).single();
        assertThat(validated).isNotEqualTo(code);
        assertThat(sealed.verify(validated)).hasValueSatisfying(v -> {
            assertThat(v.kind()).isEqualTo("current");
            assertThat(v.intact()).isTrue();
            assertThat(v.document().validatedByName()).isEqualTo("Mehdi Tazi");
            assertThat(v.document().signatureHash()).isNotNull();
        });
        assertThat(sealed.verify(code)).hasValueSatisfying(v -> assertThat(v.kind()).isEqualTo("superseded"));
        assertThat(sealed.verify("CRA-0101-0000-0000000000")).isEmpty();
    }

    @Test
    void rejection_requires_a_reason_and_clears_the_seal() throws Exception {
        String id = fullDraftAndSubmit();
        mvc.perform(json(admin, post("/api/timesheets/" + id + "/decision"), "{\"kind\":\"REJECT\",\"reason\":\"court\"}")
                .header("If-Match", "\"2\"")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Motif obligatoire (10 à 1000 caractères)."));
        mvc.perform(json(admin, post("/api/timesheets/" + id + "/decision"), "{\"kind\":\"REJECT\",\"reason\":\"Merci de corriger le 3.\"}")
                .header("If-Match", "\"2\"")).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT \"authCode\" IS NULL AND snapshot IS NULL FROM \"Timesheet\" WHERE id = :id").param("id", id)
                .query(Boolean.class).single()).isTrue();
        assertThat(fx.audits("Timesheet", id, "REJECT")).isEqualTo(1);
        // Le freelance peut de nouveau saisir (statut « À corriger »).
        mvc.perform(json(freelanceUser, put("/api/timesheets/draft"), draft(3, daysJson(workingDays(), null)))).andExpect(status().isOk());
    }

    @Test
    void bulk_validation_only_validates_clean_timesheets() throws Exception {
        fullDraftAndSubmit();
        mvc.perform(as(manager, post("/api/timesheets/validate-clean"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.validated").value(1)).andExpect(jsonPath("$.remaining").value(0));
        mvc.perform(as(otherManager, post("/api/timesheets/validate-clean"))).andExpect(jsonPath("$.validated").value(0));
    }

    @Test
    void editor_and_history_are_scoped_to_the_freelancer() throws Exception {
        fullDraftAndSubmit();
        mvc.perform(as(freelanceUser, get("/api/timesheets/editor").param("month", MONTH.toString())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.editor.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.editor.rates.dailyRateCents").value(65000))
                .andExpect(jsonPath("$.signature.version").isNumber());
        mvc.perform(as(freelanceUser, get("/api/timesheets"))).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(as(otherManager, get("/api/timesheets"))).andExpect(jsonPath("$.length()").value(0));
    }
}
