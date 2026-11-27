package com.freelancehub.gdpr.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.freelancehub.gdpr.internal.RetentionConfiguration.RetentionDatabase;
import com.freelancehub.gdpr.internal.RetentionPurge.Report;
import com.freelancehub.platform.FileStorage;
import com.freelancehub.shared.Ids;
import com.freelancehub.shared.Purgeable;
import com.freelancehub.shared.Purgeable.Line;
import com.freelancehub.shared.Role;
import com.freelancehub.support.ApiTest;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * E7 : export RGPD ({@code GET /api/gdpr/export}, mêmes champs et même ordre que la route Next.js) et purge de rétention
 * (portage de scripts/retention.ts) : simulation, application en fh_retention, anonymisation, verrous des CRA figés
 * intacts hors de la transaction de la purge, fichiers supprimés après validation (clés contrôlées). Rôles de
 * backend/db/roles.sql créés dans la base de test ; stockage dans un dossier temporaire propre au test.
 */
@TestPropertySource(properties = {
        "freelancehub.retention.enabled=true",
        "freelancehub.retention.datasource.username=fh_retention",
        "freelancehub.retention.datasource.password=" + GdprIT.RETENTION_PASSWORD})
class GdprIT extends ApiTest {

    static final String RETENTION_PASSWORD = "fh_retention-test-local";
    static final String APP_PASSWORD = "fh_app-test-local";
    static final Path STORAGE = tempStorage();
    static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAADElEQVR4nGNgIB0AAAA0AAF2Xq7DAAAAAElFTkSuQmCC");
    private static boolean rolesReady;

    @Autowired DataSource dataSource;
    @Autowired JdbcConnectionDetails connection;
    @Autowired RetentionPurge purge;
    @Autowired RetentionDatabase retention;
    @Autowired List<Purgeable> purgeables;
    @Autowired FileStorage storage;
    @Autowired JsonMapper json;

    private static Path tempStorage() {
        try {
            return Files.createTempDirectory("gdpr-it-storage");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        registry.add("freelancehub.storage.dir", STORAGE::toString);
    }

    /** backend/db/roles.sql (rôles fh_rw, fh_app, fh_retention et droits), comme en production, puis mots de passe locaux. */
    @BeforeEach
    void roles() throws Exception {
        if (rolesReady) return;
        String script = Files.readString(Path.of("db/roles.sql")); // répertoire courant : backend/
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute(script);
            s.execute("ALTER ROLE fh_retention PASSWORD '" + RETENTION_PASSWORD + "'");
            s.execute("ALTER ROLE fh_app PASSWORD '" + APP_PASSWORD + "'");
        }
        rolesReady = true;
    }

    // ---------- Outils ----------

    private static Timestamp ts(LocalDateTime t) {
        return Timestamp.valueOf(t);
    }

    private static LocalDateTime utcNow() {
        return LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC);
    }

    private String key(String folder, String ext) throws IOException {
        String key = FileStorage.newKey(folder, ext);
        storage.put(key, PNG);
        return key;
    }

    private void age(String key, Age age) throws IOException {
        Files.setLastModifiedTime(STORAGE.resolve(key), FileTime.from(Instant.now().minus(age.amount, age.unit)));
    }

    record Age(long amount, ChronoUnit unit) {}

    private boolean stored(String key) {
        return Files.exists(STORAGE.resolve(key));
    }

    /** CRA figé (créé en brouillon avec ses jours, puis passé au statut : les triggers refusent l'inverse). */
    private String frozenTimesheet(String freelancerId, String poId, String contractId, String month, String status,
                                   String signatureKey, String comment) {
        String id = fx.timesheet(freelancerId, poId, contractId, month, "DRAFT", 2);
        jdbc.sql("""
                INSERT INTO "TimesheetDay" (id, "timesheetId", date, "workHalfDays", "absenceHalfDays", "overtimeHours",
                                            "onCall", comment)
                VALUES (:id, :t, CAST(:d AS date), 2, 0, 0, false, :c)
                """).param("id", Ids.newId()).param("t", id).param("d", month).param("c", comment).update();
        // Code d'authenticité posé, comme un CRA scellé : toute modification ultérieure est « interdite ».
        jdbc.sql("""
                UPDATE "Timesheet" SET status = CAST(:s AS "TimesheetStatus"), "signatureKey" = :k, "authCode" = 'TEST-' || id
                 WHERE id = :id
                """).param("s", status).param("k", signatureKey).param("id", id).update();
        return id;
    }

    private void audit(String actorId, String entity, String entityId, String action, String payload, LocalDateTime at) {
        jdbc.sql("""
                INSERT INTO "AuditLog" (id, "actorId", entity, "entityId", action, payload, "createdAt")
                VALUES (:id, :a, :e, :eid, :act, CAST(:p AS jsonb), :at)
                """).param("id", Ids.newId()).param("a", actorId).param("e", entity).param("eid", entityId)
                .param("act", action).param("p", payload).param("at", ts(at)).update();
    }

    private Map<String, Integer> counts(Report report) {
        return report.lines().stream().collect(java.util.stream.Collectors.toMap(Line::label, Line::count, (a, b) -> a,
                java.util.LinkedHashMap::new));
    }

    // ---------- Export ----------

    record Person(String userId, String freelancerId, String timesheetId, String contractId, String poId) {}

    private Person exportFixture(String name) throws IOException {
        String manager = userWith(Role.MANAGER, "Mehdi Tazi");
        String user = userWith(Role.FREELANCE, name);
        String f = fx.freelancer(user);
        jdbc.sql("UPDATE \"Freelancer\" SET company = 'Zoé SARL', siret = '12345678901234' WHERE id = :id").param("id", f).update();
        String mission = fx.mission("Refonte RGPD", manager, "MA", "2026-01-01", "2026-12-31");
        String po = fx.purchaseOrder(mission, "PO-G-" + Ids.newId().substring(28), 100, "2026-01-01", "2026-12-31");
        String contract = fx.contract(f, mission, 60000, "2026-01-01", "2026-12-31");
        String sheet = frozenTimesheet(f, po, contract, "2026-09-01", "VALIDATED", null, "Déplacement client");
        jdbc.sql("""
                INSERT INTO "Absence" (id, "freelancerId", kind, "startDate", "endDate", comment)
                VALUES (:id, :f, 'LEAVE', DATE '2026-11-09', DATE '2026-11-13', 'Congés posés')
                """).param("id", Ids.newId()).param("f", f).update();
        fx.document(f, "KBIS", null);
        jdbc.sql("INSERT INTO \"Signature\" (id, \"freelancerId\", \"fileKey\", \"mimeType\") VALUES (:id, :f, :k, 'image/png')")
                .param("id", Ids.newId()).param("f", f).param("k", key("signatures", "png")).update();
        jdbc.sql("INSERT INTO \"ReminderLog\" (id, \"freelancerId\", month, kind) VALUES (:id, :f, DATE '2026-10-01', 'J-3')")
                .param("id", Ids.newId()).param("f", f).update();
        // Décision d'un tiers sur son CRA (motif), son propre événement de sécurité (IP), et un événement de sécurité
        // d'un tiers qui la cite : celui-ci ne la concerne pas (il concerne son auteur).
        audit(manager, "Timesheet", sheet, "REJECT", "{\"reason\":\"motif-export\"}", utcNow().minusMinutes(3));
        audit(user, "Security", user, "LOGIN", "{\"ip\":\"203.0.113.12\"}", utcNow().minusMinutes(2));
        audit(manager, "Security", f, "ACCESS_DENIED", "{\"path\":\"/tiers\"}", utcNow().minusMinutes(1));
        return new Person(user, f, sheet, contract, po);
    }

    @Test
    void freelance_exports_own_data_with_the_nextjs_shape() throws Exception {
        Person zoe = exportFixture("Zoé Martin");
        Person other = exportFixture("Sofia Amrani");
        var res = mvc.perform(as(zoe.userId(), get("/api/gdpr/export").param("freelancerId", other.freelancerId())))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"donnees-Zoe-Martin.json\""))
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn().getResponse();
        assertThat(res.getContentType()).startsWith("application/json");
        String body = res.getContentAsString(StandardCharsets.UTF_8);
        // Le paramètre est ignoré pour un freelance : jamais les données d'un autre.
        assertThat(body).contains("Zoé Martin").doesNotContain("Sofia Amrani").doesNotContain(other.freelancerId());
        assertThat(body).startsWith("{\n  \"exportedAt\": \"").contains("\n  \"generator\": \"Freelance Hub\",\n  \"data\": {\n    \"id\": ");

        JsonNode root = json.readTree(body);
        assertThat(root.propertyNames()).containsExactly("exportedAt", "generator", "data");
        JsonNode data = root.get("data");
        assertThat(data.propertyNames()).containsExactly("id", "jobTitle", "company", "siret", "createdAt", "user",
                "contracts", "timesheets", "absences", "documents", "signature", "auditTrail", "reminders");
        assertThat(data.get("user").propertyNames()).containsExactly("name", "email", "role", "active", "createdAt");
        assertThat(data.get("contracts").get(0).propertyNames()).containsExactly("startDate", "endDate", "dailyRateCents",
                "overtimeHourlyRateCents", "onCallRateCents", "currency", "mission");
        assertThat(data.get("contracts").get(0).get("startDate").asString()).isEqualTo("2026-01-01T00:00:00.000Z");
        JsonNode sheet = data.get("timesheets").get(0);
        assertThat(sheet.propertyNames()).containsExactly("month", "status", "dailyRateCents", "overtimeHourlyRateCents",
                "onCallRateCents", "totalAbsenceHalfDays", "submittedAt", "validatedAt", "rejectionReason", "totalWorkHalfDays",
                "totalOvertimeHours", "totalOnCall", "totalAmountCents", "authCode", "purchaseOrder", "days");
        assertThat(sheet.get("month").asString()).isEqualTo("2026-09-01T00:00:00.000Z");
        assertThat(sheet.get("days").get(0).propertyNames()).containsExactly("date", "workHalfDays", "absenceHalfDays",
                "half", "overtimeHours", "onCall", "comment", "exceptionReason");
        assertThat(sheet.get("days").get(0).get("comment").asString()).isEqualTo("Déplacement client");
        assertThat(data.get("absences").get(0).propertyNames()).containsExactly("kind", "startDate", "endDate", "comment", "createdAt");
        assertThat(data.get("documents").get(0).propertyNames()).containsExactly("kind", "expiresAt", "fileName", "uploadedAt");
        assertThat(data.get("signature").propertyNames()).containsExactly("uploadedAt", "imagePngBase64");
        assertThat(data.get("signature").get("imagePngBase64").asString()).isEqualTo(Base64.getEncoder().encodeToString(PNG));
        assertThat(data.get("reminders").get(0).propertyNames()).containsExactly("month", "kind", "sentAt");

        // Journal : ses actions (détails compris) et les actions de tiers sur ses objets, sans l'identité des tiers.
        JsonNode trail = data.get("auditTrail");
        assertThat(trail.size()).isEqualTo(2);
        assertThat(trail.get(0).propertyNames()).containsExactly("createdAt", "entity", "entityId", "action", "payload", "byYou");
        assertThat(trail.get(0).get("payload").get("reason").asString()).isEqualTo("motif-export");
        assertThat(trail.get(0).get("byYou").asBoolean()).isFalse();
        assertThat(trail.get(1).get("payload").get("ip").asString()).isEqualTo("203.0.113.12");
        assertThat(trail.get(1).get("byYou").asBoolean()).isTrue();
        assertThat(body).doesNotContain("actorId").doesNotContain("/tiers");

        // Même ligne de journal que Next.js, écrite après la lecture (absente de l'export lui-même).
        assertThat(fx.audits("Freelancer", zoe.freelancerId(), "RGPD_EXPORT")).isEqualTo(1);
        assertThat(jdbc.sql("""
                SELECT "actorId" = :u AND payload IS NULL FROM "AuditLog"
                 WHERE entity = 'Freelancer' AND "entityId" = :f AND action = 'RGPD_EXPORT'
                """).param("u", zoe.userId()).param("f", zoe.freelancerId()).query(Boolean.class).single()).isTrue();
    }

    @Test
    void admin_exports_anyone_other_roles_are_refused_and_unknown_is_404() throws Exception {
        Person karim = exportFixture("Karim Benali");
        String admin = userWith(Role.ADMIN, "Inès Lahlou");
        String body = mvc.perform(as(admin, get("/api/gdpr/export").param("freelancerId", karim.freelancerId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat((String) JsonPath.read(body, "$.data.id")).isEqualTo(karim.freelancerId());
        assertThat(jdbc.sql("SELECT \"actorId\" FROM \"AuditLog\" WHERE \"entityId\" = :f AND action = 'RGPD_EXPORT'")
                .param("f", karim.freelancerId()).query(String.class).single()).isEqualTo(admin);
        mvc.perform(as(admin, get("/api/gdpr/export"))).andExpect(status().isNotFound());
        mvc.perform(as(admin, get("/api/gdpr/export").param("freelancerId", "inconnu"))).andExpect(status().isNotFound());
        mvc.perform(as(userWith(Role.MANAGER, "Salma Berrada"), get("/api/gdpr/export").param("freelancerId", karim.freelancerId())))
                .andExpect(status().isForbidden());
        mvc.perform(as(userWith(Role.FINANCE, "Youssef Kettani"), get("/api/gdpr/export"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/gdpr/export")).andExpect(status().isUnauthorized());
        // Compte freelance sans fiche : rien à exporter.
        mvc.perform(as(userWith(Role.FREELANCE, "Sans Fiche"), get("/api/gdpr/export"))).andExpect(status().isNotFound());
    }

    @Test
    void export_is_limited_to_five_per_hour() throws Exception {
        Person nadia = exportFixture("Nadia Cherif");
        for (int i = 0; i < 5; i++) mvc.perform(as(nadia.userId(), get("/api/gdpr/export"))).andExpect(status().isOk());
        mvc.perform(as(nadia.userId(), get("/api/gdpr/export"))).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"));
    }

    // ---------- Purge ----------

    record PurgeFixture(String oldTimesheet, String keptTimesheet, String p, String pUser, String pTimesheet, String q,
                        String qUser, String r, String s, String t, String pSignature, String qSignature, String pDocument,
                        String oldDocumentFile, String oldTimesheetSignature, String orphanSignature, String orphanDocument,
                        String freshOrphan, String keptAbsence, String pAbsence) {}

    /** Données échues et non échues, datées par rapport à maintenant (comme le test e2e de la purge). */
    private PurgeFixture purgeFixture() throws IOException {
        LocalDateTime now = utcNow();
        String manager = userWith(Role.MANAGER, "Manager Purge");
        String mission = fx.mission("Mission ancienne", manager, "FR", "2013-01-01", "2026-12-31");
        String po = fx.purchaseOrder(mission, "PO-P-" + Ids.newId().substring(28), 9999, "2013-01-01", "2026-12-31");

        // Freelance actif : un CRA de plus de 10 ans (exercice 2014) et un CRA récent figé, qui reste verrouillé.
        String active = fx.freelancer(userWith(Role.FREELANCE, "Actif Purge"));
        String activeContract = fx.contract(active, mission, 60000, "2013-01-01", "2026-12-31");
        String oldSignature = key("signatures", "png");
        age(oldSignature, new Age(400, ChronoUnit.DAYS));
        String oldTimesheet = frozenTimesheet(active, po, activeContract, "2014-03-01", "VALIDATED", oldSignature, "ancien");
        String keptTimesheet = frozenTimesheet(active, po, activeContract, now.toLocalDate().withDayOfMonth(1).minusMonths(1).toString(),
                "VALIDATED", null, "récent");

        // Journal : transition de 11 ans (supprimée), de 9 ans (gardée) ; téléchargements, sécurité et autres à 13 / 11 mois.
        audit(manager, "Timesheet", oldTimesheet, "VALIDATE", null, now.minusYears(11));
        audit(manager, "Timesheet", keptTimesheet, "VALIDATE", null, now.minusYears(9));
        audit(manager, "Timesheet", keptTimesheet, "PDF_DOWNLOAD", null, now.minusMonths(13));
        audit(manager, "Timesheet", keptTimesheet, "XLSX_DOWNLOAD", null, now.minusMonths(11));
        audit(null, "Security", "anonyme", "LOGIN_DENIED", "{\"ip\":\"198.51.100.1\"}", now.minusMonths(13));
        audit(null, "Security", "anonyme", "LOGIN_DENIED", "{\"ip\":\"198.51.100.2\"}", now.minusMonths(11));
        audit(manager, "Mission", mission, "UPDATE", null, now.minusMonths(13));
        // Relances : 13 mois (supprimée), 11 mois (gardée).
        jdbc.sql("INSERT INTO \"ReminderLog\" (id, \"freelancerId\", month, kind, \"sentAt\") VALUES (:id, :f, DATE '2025-01-01', 'LATE', :at)")
                .param("id", Ids.newId()).param("f", active).param("at", ts(now.minusMonths(13))).update();
        jdbc.sql("INSERT INTO \"ReminderLog\" (id, \"freelancerId\", month, kind, \"sentAt\") VALUES (:id, :f, DATE '2025-02-01', 'LATE', :at)")
                .param("id", Ids.newId()).param("f", active).param("at", ts(now.minusMonths(11))).update();
        // Absences : terminée depuis 3 ans et 10 jours (supprimée), 3 ans moins 10 jours (gardée).
        jdbc.sql("""
                INSERT INTO "Absence" (id, "freelancerId", kind, "startDate", "endDate") VALUES
                  (:a, :f, 'LEAVE', :s1, :e1), (:b, :f, 'SICK', :s2, :e2)
                """).param("a", Ids.newId()).param("b", Ids.newId()).param("f", active)
                .param("s1", now.toLocalDate().minusYears(3).minusDays(12)).param("e1", now.toLocalDate().minusYears(3).minusDays(10))
                .param("s2", now.toLocalDate().minusYears(3).plusDays(8)).param("e2", now.toLocalDate().minusYears(3).plusDays(10)).update();
        String keptAbsence = jdbc.sql("SELECT id FROM \"Absence\" WHERE \"freelancerId\" = :f AND kind = 'SICK'").param("f", active)
                .query(String.class).single();
        // Pièces : expirée depuis 5 ans et 10 jours (supprimée, avec son fichier), Kbis sans expiration déposé il y a
        // 5 ans et 10 jours (supprimé), expirée depuis 4 ans (gardée).
        String oldDocumentFile = key("documents", "pdf");
        jdbc.sql("""
                INSERT INTO "FreelancerDocument" (id, "freelancerId", kind, "expiresAt", "fileKey", "uploadedAt") VALUES
                  (:a, :f, 'URSSAF', :e1, :k, :u1), (:b, :f, 'KBIS', NULL, NULL, :u2), (:c, :f, 'INSURANCE', :e3, NULL, :u3)
                """).param("a", Ids.newId()).param("b", Ids.newId()).param("c", Ids.newId()).param("f", active)
                .param("e1", now.toLocalDate().minusYears(5).minusDays(10)).param("k", oldDocumentFile)
                .param("u1", ts(now.minusYears(6))).param("u2", ts(now.minusYears(5).minusDays(10)))
                .param("e3", now.toLocalDate().minusYears(4)).param("u3", ts(now.minusYears(5))).update();

        // P : désactivé depuis 3 ans et 10 jours, dernier contrat terminé depuis 3 ans et 20 jours → anonymisé. Sa
        // signature est figée sur un CRA conservé (2023) : l'image reste.
        String pUser = userWith(Role.FREELANCE, "Paul Dormant");
        String p = fx.freelancer(pUser);
        jdbc.sql("UPDATE \"Freelancer\" SET company = 'Paul SARL', siret = '11111111111111', \"jobTitle\" = 'Architecte' WHERE id = :id")
                .param("id", p).update();
        jdbc.sql("UPDATE \"User\" SET \"entraOid\" = :oid WHERE id = :id").param("oid", Ids.newId()).param("id", pUser).update();
        String pContract = fx.contract(p, mission, 60000, "2022-01-01", now.toLocalDate().minusYears(3).minusDays(20).toString());
        String pSignature = key("signatures", "png");
        jdbc.sql("INSERT INTO \"Signature\" (id, \"freelancerId\", \"fileKey\", \"mimeType\") VALUES (:id, :f, :k, 'image/png')")
                .param("id", Ids.newId()).param("f", p).param("k", pSignature).update();
        String pTimesheet = frozenTimesheet(p, po, pContract, "2023-01-01", "VALIDATED", pSignature, "commentaire privé");
        String pDocument = key("documents", "pdf");
        jdbc.sql("""
                INSERT INTO "FreelancerDocument" (id, "freelancerId", kind, "expiresAt", "fileKey") VALUES (:id, :f, 'URSSAF', :e, :k)
                """).param("id", Ids.newId()).param("f", p).param("e", now.toLocalDate().plusMonths(2)).param("k", pDocument).update();
        jdbc.sql("""
                INSERT INTO "Absence" (id, "freelancerId", kind, "startDate", "endDate", comment)
                VALUES (:id, :f, 'LEAVE', :s, :e, 'Raison personnelle')
                """).param("id", Ids.newId()).param("f", p).param("s", now.toLocalDate().minusYears(2))
                .param("e", now.toLocalDate().minusYears(2).plusDays(2)).update();
        String pAbsence = jdbc.sql("SELECT id FROM \"Absence\" WHERE \"freelancerId\" = :f").param("f", p).query(String.class).single();
        audit(manager, "Freelancer", p, "UPDATE", "{\"email\":\"paul@example.test\"}", now.minusYears(4));
        audit(manager, "Timesheet", pTimesheet, "VALIDATE", "{\"note\":\"gardée\"}", now.minusYears(3));
        jdbc.sql("UPDATE \"User\" SET active = false, \"deactivatedAt\" = :at WHERE id = :id")
                .param("at", ts(now.minusYears(3).minusDays(10))).param("id", pUser).update();

        // Q : même situation, signature figée nulle part → image supprimée.
        String qUser = userWith(Role.FREELANCE, "Quentin Dormant");
        String q = fx.freelancer(qUser);
        fx.contract(q, mission, 60000, "2021-01-01", now.toLocalDate().minusYears(4).toString());
        String qSignature = key("signatures", "png");
        jdbc.sql("INSERT INTO \"Signature\" (id, \"freelancerId\", \"fileKey\", \"mimeType\") VALUES (:id, :f, :k, 'image/png')")
                .param("id", Ids.newId()).param("f", q).param("k", qSignature).update();
        jdbc.sql("UPDATE \"User\" SET active = false, \"deactivatedAt\" = :at WHERE id = :id")
                .param("at", ts(now.minusYears(3).minusDays(1))).param("id", qUser).update();

        // R : désactivé depuis 4 ans mais contrat terminé il y a 2 ans ; S : déjà anonymisé ; T : désactivé il y a 2 ans.
        String rUser = userWith(Role.FREELANCE, "Rita Recente");
        String r = fx.freelancer(rUser);
        fx.contract(r, mission, 60000, "2020-01-01", now.toLocalDate().minusYears(2).toString());
        jdbc.sql("UPDATE \"User\" SET active = false, \"deactivatedAt\" = :at WHERE id = :id")
                .param("at", ts(now.minusYears(4))).param("id", rUser).update();
        String sUser = userWith(Role.FREELANCE, "Ancien freelance");
        String s = fx.freelancer(sUser);
        jdbc.sql("UPDATE \"User\" SET active = false, \"deactivatedAt\" = :at, email = 'anonyme+' || id || '@anonyme.invalid' WHERE id = :id")
                .param("at", ts(now.minusYears(5))).param("id", sUser).update();
        String tUser = userWith(Role.FREELANCE, "Tom Recent");
        String t = fx.freelancer(tUser);
        jdbc.sql("UPDATE \"User\" SET active = false, \"deactivatedAt\" = :at WHERE id = :id")
                .param("at", ts(now.minusYears(2))).param("id", tUser).update();

        // Fichiers orphelins : deux clés anciennes (supprimées), une clé récente (délai de grâce de 24 h), un nom hors
        // format (compté comme retention.ts, jamais supprimé).
        String orphanSignature = key("signatures", "png");
        age(orphanSignature, new Age(2, ChronoUnit.DAYS));
        String orphanDocument = key("documents", "pdf");
        age(orphanDocument, new Age(2, ChronoUnit.DAYS));
        String freshOrphan = key("signatures", "png");
        Files.writeString(STORAGE.resolve("documents/notes.txt"), "hors format");
        age("documents/notes.txt", new Age(2, ChronoUnit.DAYS));
        return new PurgeFixture(oldTimesheet, keptTimesheet, p, pUser, pTimesheet, q, qUser, r, s, t, pSignature, qSignature,
                pDocument, oldDocumentFile, oldSignature, orphanSignature, orphanDocument, freshOrphan, keptAbsence, pAbsence);
    }

    private int count(String sql, Object... params) {
        JdbcClient.StatementSpec spec = jdbc.sql(sql);
        for (int i = 0; i < params.length; i++) spec = spec.param("p" + i, params[i]);
        return spec.query(Integer.class).single();
    }

    @Test
    void purge_simulates_then_applies_like_retention_ts() throws Exception {
        PurgeFixture fxp = purgeFixture();

        // 1. Simulation (défaut) : mêmes lignes que retention.ts, rien n'est modifié.
        Report simulation = purge.run(false);
        assertThat(simulation.applied()).isFalse();
        assertThat(counts(simulation)).containsExactly(
                Map.entry("CRA de plus de 10 ans", 1),
                Map.entry("Journal d'audit de plus de 10 ans", 1),
                Map.entry("Traces de téléchargement de plus d'un an", 1),
                Map.entry("Événements de sécurité de plus de 12 mois", 1),
                Map.entry("Relances de plus d'un an", 1),
                Map.entry("Absences terminées depuis plus de 3 ans", 1),
                Map.entry("Pièces expirées depuis plus de 5 ans", 2),
                Map.entry("Comptes désactivés à anonymiser", 2),
                Map.entry("Fichiers orphelins (signatures, pièces)", 3));
        assertThat(count("SELECT count(*) FROM \"Timesheet\" WHERE id = :p0", fxp.oldTimesheet())).isEqualTo(1);
        assertThat(stored(fxp.orphanSignature())).isTrue();
        assertThat(jdbc.sql("SELECT name FROM \"User\" WHERE id = :id").param("id", fxp.pUser()).query(String.class).single())
                .isEqualTo("Paul Dormant");

        // La commande sans --apply est une simulation.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream previous = System.out;
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        try {
            new RetentionCommand(purge).run(new DefaultApplicationArguments());
        } finally {
            System.setOut(previous);
        }
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("CRA de plus de 10 ans")
                .contains("Simulation : rien n'a été modifié. Relancer avec --apply pour exécuter.");
        assertThat(count("SELECT count(*) FROM \"Timesheet\" WHERE id = :p0", fxp.oldTimesheet())).isEqualTo(1);

        // 2. Application : une transaction fh_retention, verrous levés pour elle seule.
        int sessionVersion = fx.sessionVersion(fxp.pUser());
        Report applied = purge.run(true);
        assertThat(applied.applied()).isTrue();
        assertThat(counts(applied)).isEqualTo(counts(simulation));

        // CRA de plus de 10 ans supprimé (jours compris), CRA récent intact.
        assertThat(count("SELECT count(*) FROM \"Timesheet\" WHERE id = :p0", fxp.oldTimesheet())).isZero();
        assertThat(count("SELECT count(*) FROM \"TimesheetDay\" WHERE \"timesheetId\" = :p0", fxp.oldTimesheet())).isZero();
        assertThat(count("SELECT count(*) FROM \"Timesheet\" WHERE id = :p0", fxp.keptTimesheet())).isEqualTo(1);
        // Journal, relances, absences, pièces : seules les lignes échues ont disparu.
        assertThat(count("SELECT count(*) FROM \"AuditLog\" WHERE \"entityId\" = :p0", fxp.oldTimesheet())).isZero();
        assertThat(count("SELECT count(*) FROM \"AuditLog\" WHERE \"entityId\" = :p0 AND action IN ('VALIDATE', 'XLSX_DOWNLOAD')",
                fxp.keptTimesheet())).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM \"AuditLog\" WHERE action = 'PDF_DOWNLOAD' AND \"entityId\" = :p0", fxp.keptTimesheet())).isZero();
        assertThat(count("SELECT count(*) FROM \"AuditLog\" WHERE entity = 'Security' AND payload->>'ip' LIKE '198.51.100.%'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM \"AuditLog\" WHERE entity = 'Mission' AND action = 'UPDATE'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM \"ReminderLog\" WHERE month IN (DATE '2025-01-01', DATE '2025-02-01')")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM \"Absence\" WHERE id = :p0", fxp.keptAbsence())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM \"FreelancerDocument\" WHERE kind = 'INSURANCE' AND \"fileKey\" IS NULL")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM \"FreelancerDocument\" WHERE \"fileKey\" = :p0", fxp.oldDocumentFile())).isZero();

        // Anonymisation de P et Q (et d'eux seuls) : compte, fiche, commentaires, détails du journal, signature, pièces.
        Map<String, Object> pRow = jdbc.sql("""
                SELECT u.name, u.email, u."entraOid", u."sessionVersion", f.company, f.siret, f."jobTitle"
                  FROM "User" u JOIN "Freelancer" f ON f."userId" = u.id WHERE u.id = :id
                """).param("id", fxp.pUser()).query().singleRow();
        assertThat(pRow.get("name")).isEqualTo("Ancien freelance");
        assertThat(pRow.get("email")).isEqualTo("anonyme+" + fxp.pUser() + "@anonyme.invalid");
        assertThat(pRow.get("entraOid")).isNull();
        assertThat(pRow.get("sessionVersion")).isEqualTo(sessionVersion + 1);
        assertThat(pRow.get("company")).isNull();
        assertThat(pRow.get("siret")).isNull();
        assertThat(pRow.get("jobTitle")).isEqualTo("—");
        assertThat(jdbc.sql("SELECT email FROM \"User\" WHERE id = :id").param("id", fxp.qUser()).query(String.class).single())
                .isEqualTo("anonyme+" + fxp.qUser() + "@anonyme.invalid");
        // Commentaires effacés sur un CRA validé (verrouillé) : possible dans la seule transaction de la purge.
        assertThat(count("SELECT count(*) FROM \"TimesheetDay\" WHERE \"timesheetId\" = :p0 AND comment IS NULL", fxp.pTimesheet())).isEqualTo(1);
        assertThat(jdbc.sql("SELECT status::text FROM \"Timesheet\" WHERE id = :id").param("id", fxp.pTimesheet())
                .query(String.class).single()).isEqualTo("VALIDATED");
        assertThat(count("SELECT count(*) FROM \"Absence\" WHERE id = :p0 AND comment IS NULL", fxp.pAbsence())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM \"AuditLog\" WHERE entity = 'Freelancer' AND \"entityId\" = :p0 AND payload IS NULL",
                fxp.p())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM \"AuditLog\" WHERE \"entityId\" = :p0 AND payload IS NOT NULL", fxp.pTimesheet())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM \"Signature\" WHERE \"freelancerId\" IN (:p0, :p1)", fxp.p(), fxp.q())).isZero();
        assertThat(count("SELECT count(*) FROM \"FreelancerDocument\" WHERE \"freelancerId\" = :p0", fxp.p())).isZero();
        // R, S, T : inchangés.
        assertThat(count("SELECT count(*) FROM \"User\" u JOIN \"Freelancer\" f ON f.\"userId\" = u.id "
                + "WHERE f.id IN (:p0, :p1) AND u.name IN ('Rita Recente', 'Tom Recent')", fxp.r(), fxp.t())).isEqualTo(2);

        // Fichiers, après validation : pièces et signature non figée supprimées ; signature figée sur un CRA conservé
        // gardée ; orphelins anciens supprimés ; orphelin récent et nom hors format gardés.
        assertThat(stored(fxp.oldDocumentFile())).isFalse();
        assertThat(stored(fxp.pDocument())).isFalse();
        assertThat(stored(fxp.qSignature())).isFalse();
        assertThat(stored(fxp.pSignature())).isTrue();
        assertThat(stored(fxp.orphanSignature())).isFalse();
        assertThat(stored(fxp.orphanDocument())).isFalse();
        assertThat(stored(fxp.freshOrphan())).isTrue();
        assertThat(Files.exists(STORAGE.resolve("documents/notes.txt"))).isTrue();
        // La signature du CRA supprimé n'était pas orpheline avant la purge : elle l'est au passage suivant.
        assertThat(stored(fxp.oldTimesheetSignature())).isTrue();
        assertThat(applied.filesRemoved()).isEqualTo(5);

        // 3. Hors de la transaction de la purge, les CRA figés restent verrouillés, y compris sur la même connexion
        // fh_retention (le réglage était local à la transaction) et pour le rôle applicatif qui l'active.
        JdbcClient retentionJdbc = retention.jdbc();
        assertThat(retentionJdbc.sql("SELECT coalesce(current_setting('app.retention_purge', true), '')").query(String.class).single())
                .isEmpty();
        assertThatThrownBy(() -> retentionJdbc.sql("UPDATE \"Timesheet\" SET \"totalAmountCents\" = 1 WHERE id = :id")
                .param("id", fxp.keptTimesheet()).update()).hasMessageContaining("modification interdite");
        assertThatThrownBy(() -> retentionJdbc.sql("DELETE FROM \"TimesheetDay\" WHERE \"timesheetId\" = :id")
                .param("id", fxp.pTimesheet()).update()).hasMessageContaining("verrouillés");
        try (Connection app = DriverManager.getConnection(connection.getJdbcUrl(), "fh_app", APP_PASSWORD)) {
            app.setAutoCommit(false);
            try (Statement st = app.createStatement()) {
                st.execute("SELECT set_config('app.retention_purge', 'on', true)");
                assertThatThrownBy(() -> st.executeUpdate("DELETE FROM \"Timesheet\" WHERE id = '" + fxp.keptTimesheet() + "'"))
                        .hasMessageContaining("suppression interdite");
            }
            app.rollback();
        }

        // 4. Passage suivant : plus rien d'échu ; la signature de l'ancien CRA est devenue orpheline (et notes.txt reste).
        Report next = purge.run(false);
        assertThat(counts(next).values().stream().mapToInt(Integer::intValue).sum() - counts(next).get("Fichiers orphelins (signatures, pièces)"))
                .isZero();
        assertThat(counts(next).get("Fichiers orphelins (signatures, pièces)")).isEqualTo(2);
    }

    @Test
    void purge_refuses_any_role_but_fh_retention() {
        for (String[] credentials : List.of(new String[] {"fh_app", APP_PASSWORD},
                new String[] {connection.getUsername(), connection.getPassword()})) {
            com.zaxxer.hikari.HikariDataSource pool = new com.zaxxer.hikari.HikariDataSource();
            pool.setJdbcUrl(connection.getJdbcUrl());
            pool.setUsername(credentials[0]);
            pool.setPassword(credentials[1]);
            pool.setMaximumPoolSize(1);
            try (RetentionDatabase other = new RetentionDatabase(JdbcClient.create(pool),
                    new TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(pool)), pool)) {
                RetentionPurge refused = new RetentionPurge(other, purgeables, storage, 12);
                assertThatThrownBy(() -> refused.run(false)).isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("fh_retention");
                assertThatThrownBy(() -> refused.run(true)).isInstanceOf(IllegalStateException.class);
            }
        }
    }

    /**
     * E8-SEC-04 : journal d'audit et de sécurité en ajout seul. Rôle applicatif (backend/db/roles.sql) : ajout et lecture,
     * ni modification ni suppression (droits) ; tout autre rôle, propriétaire et superutilisateur compris : refusés par
     * le trigger de V17, sauf dans la transaction de la purge (fh_retention, couverte par
     * {@link #purge_simulates_then_applies_like_retention_ts}).
     */
    @Test
    void audit_log_is_append_only_outside_the_retention_purge() throws Exception {
        String actor = fx.user("Karim Benali", Role.FREELANCE);
        String row = Ids.newId();
        audit(actor, "Security", actor, "LOGIN", "{\"provider\": \"dev\"}", utcNow());
        try (Connection app = DriverManager.getConnection(connection.getJdbcUrl(), "fh_app", APP_PASSWORD);
             Statement st = app.createStatement()) {
            // Ce que fait l'application (AuditJournal) : ajout puis relecture.
            assertThat(st.executeUpdate("INSERT INTO \"AuditLog\" (id, \"actorId\", entity, \"entityId\", action) VALUES ('"
                    + row + "', NULL, 'Security', 'anonyme', 'LOGIN_DENIED')")).isEqualTo(1);
            try (var rs = st.executeQuery("SELECT count(*) FROM \"AuditLog\" WHERE id = '" + row + "'")) {
                assertThat(rs.next() && rs.getInt(1) == 1).isTrue();
            }
            // Effacer ses traces : refusé par les droits, même avec le réglage de la purge.
            assertThatThrownBy(() -> st.executeUpdate("UPDATE \"AuditLog\" SET payload = NULL WHERE \"actorId\" = '" + actor + "'"))
                    .hasMessageContaining("AuditLog").satisfies(e -> assertThat(e.getMessage()).containsAnyOf("permission", "droit"));
            assertThatThrownBy(() -> st.executeUpdate("DELETE FROM \"AuditLog\" WHERE id = '" + row + "'"))
                    .satisfies(e -> assertThat(e.getMessage()).containsAnyOf("permission", "droit"));
            assertThatThrownBy(() -> st.executeUpdate("TRUNCATE \"AuditLog\""))
                    .satisfies(e -> assertThat(e.getMessage()).containsAnyOf("permission", "droit"));
            app.setAutoCommit(false);
            st.execute("SELECT set_config('app.retention_purge', 'on', true)");
            assertThatThrownBy(() -> st.executeUpdate("DELETE FROM \"AuditLog\" WHERE id = '" + row + "'"))
                    .satisfies(e -> assertThat(e.getMessage()).containsAnyOf("permission", "droit"));
            app.rollback();
        }
        // Superutilisateur des tests (propriétaire du schéma) : le trigger refuse hors de la transaction de la purge.
        assertThatThrownBy(() -> jdbc.sql("UPDATE \"AuditLog\" SET payload = NULL WHERE \"actorId\" = :a").param("a", actor).update())
                .hasMessageContaining("Journal d'audit : modification interdite");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM \"AuditLog\" WHERE id = :id").param("id", row).update())
                .hasMessageContaining("Journal d'audit : suppression interdite");
        assertThat(count("SELECT count(*) FROM \"AuditLog\" WHERE id = :p0", row)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM \"AuditLog\" WHERE \"actorId\" = :p0 AND payload IS NOT NULL", actor)).isEqualTo(1);
        // Dans une transaction qui active la purge (superutilisateur : fh_retention_purge() vrai), permis ; annulé ici.
        new TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource))
                .executeWithoutResult(status -> {
                    JdbcClient tx = JdbcClient.create(dataSource);
                    tx.sql("SELECT set_config('app.retention_purge', 'on', true)").query(String.class).single();
                    assertThat(tx.sql("DELETE FROM \"AuditLog\" WHERE id = :id").param("id", row).update()).isEqualTo(1);
                    status.setRollbackOnly();
                });
        assertThat(count("SELECT count(*) FROM \"AuditLog\" WHERE id = :p0", row)).isEqualTo(1);
    }

    @Test
    void every_data_owning_module_contributes_its_own_purge() {
        assertThat(purgeables).extracting(Purgeable::name)
                .containsExactlyInAnyOrder("absence", "audit", "compliance", "identity", "notification", "referential", "timesheet");
    }
}
