package com.freelancehub.timesheet.internal;

import com.freelancehub.calendar.Holiday;
import com.freelancehub.calendar.Holidays;
import com.freelancehub.platform.FileStorage;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Role;
import com.freelancehub.shared.Secrets;
import com.freelancehub.timesheet.SealedDocument;
import com.freelancehub.timesheet.SealedTimesheets;
import com.freelancehub.timesheet.internal.sealing.AuthCodes;
import com.freelancehub.timesheet.internal.sealing.AuthCodes.CodeInput;
import com.freelancehub.timesheet.internal.sealing.SealedContent;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scellement des CRA et documents (portage de {@code sealTimesheet}, {@code toDocument}, {@code liveSnapshot} et
 * {@code verifyAuthCode} de {@code src/lib/documents/content.ts}). Le contenu canonique et le code sont
 * identiques à l'octet près à ceux de l'ancienne implémentation Next.js : les codes qu'elle a émis restent vérifiables
 * ({@code SealingGoldenTest}, cas figés en E8b).
 */
@Service
class Sealer implements SealedTimesheets {

    static final Set<String> FROZEN = Set.of("SUBMITTED", "VALIDATED");

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final FileStorage storage;
    private final Holidays holidays;
    private final String secret;
    private final List<String> previous;

    Sealer(JdbcClient jdbc, JsonMapper json, FileStorage storage, Holidays holidays,
           @Value("${freelancehub.auth-code.secret:}") String secret,
           @Value("${freelancehub.auth-code.previous:}") String previous) {
        this.jdbc = jdbc;
        this.json = json;
        this.storage = storage;
        this.holidays = holidays;
        this.secret = secret == null ? "" : secret.trim();
        this.previous = Secrets.previous(previous, this.secret);
    }

    /** Ligne d'un CRA avec tout ce qui figure sur le document ({@code DOCUMENT_SELECT}). */
    record Row(String id, String status, LocalDate month, Instant submittedAt, Instant validatedAt, String authCode,
               String signatureKey, String snapshot, Integer dailyRateCents, Integer overtimeHourlyRateCents,
               Integer onCallRateCents, int totalWorkHalfDays, int totalAbsenceHalfDays, int totalOvertimeHours,
               int totalOnCall, long totalAmountCents, String validatedByName, int contractDailyRateCents,
               int contractOvertimeHourlyRateCents, int contractOnCallRateCents, String currency, String company,
               String freelancerName, String currentSignatureKey, String poNumber, String missionName, String country,
               String managerName) {}

    private static final String SELECT = """
            SELECT t.id, t.status::text AS status, t.month, t."submittedAt", t."validatedAt", t."authCode",
                   t."signatureKey", t.snapshot::text AS snapshot, t."dailyRateCents", t."overtimeHourlyRateCents",
                   t."onCallRateCents", t."totalWorkHalfDays", t."totalAbsenceHalfDays", t."totalOvertimeHours",
                   t."totalOnCall", t."totalAmountCents", vb.name AS "validatedByName",
                   c."dailyRateCents" AS "cDaily", c."overtimeHourlyRateCents" AS "cOvertime",
                   c."onCallRateCents" AS "cOnCall", c.currency, f.company, fu.name AS "freelancerName",
                   s."fileKey" AS "currentSignatureKey", po.number AS "poNumber", m.name AS "missionName", m.country,
                   mu.name AS "managerName"
              FROM "Timesheet" t
              JOIN "Contract" c ON c.id = t."contractId"
              JOIN "Freelancer" f ON f.id = t."freelancerId"
              JOIN "User" fu ON fu.id = f."userId"
              LEFT JOIN "Signature" s ON s."freelancerId" = f.id
              JOIN "PurchaseOrder" po ON po.id = t."purchaseOrderId"
              JOIN "Mission" m ON m.id = po."missionId"
              JOIN "User" mu ON mu.id = m."managerId"
              LEFT JOIN "User" vb ON vb.id = t."validatedById"
            """;

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private static Integer integer(ResultSet rs, String col) throws SQLException {
        return (Integer) rs.getObject(col);
    }

    static Row map(ResultSet rs, int i) throws SQLException {
        return new Row(rs.getString("id"), rs.getString("status"), rs.getObject("month", LocalDate.class),
                instant(rs, "submittedAt"), instant(rs, "validatedAt"), rs.getString("authCode"),
                rs.getString("signatureKey"), rs.getString("snapshot"), integer(rs, "dailyRateCents"),
                integer(rs, "overtimeHourlyRateCents"), integer(rs, "onCallRateCents"), rs.getInt("totalWorkHalfDays"),
                rs.getInt("totalAbsenceHalfDays"), rs.getInt("totalOvertimeHours"), rs.getInt("totalOnCall"),
                rs.getLong("totalAmountCents"), rs.getString("validatedByName"), rs.getInt("cDaily"),
                rs.getInt("cOvertime"), rs.getInt("cOnCall"), rs.getString("currency"), rs.getString("company"),
                rs.getString("freelancerName"), rs.getString("currentSignatureKey"), rs.getString("poNumber"),
                rs.getString("missionName"), rs.getString("country"), rs.getString("managerName"));
    }

    /** Instantané figé sur le document ({@code DocumentSnapshot}). */
    record Snapshot(String freelancerName, String company, String missionName, String poNumber, String managerName,
                    String currency, String signatureHash, String validatedByName) {

        Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("freelancerName", freelancerName);
            m.put("company", company);
            m.put("missionName", missionName);
            m.put("poNumber", poNumber);
            m.put("managerName", managerName);
            m.put("currency", currency);
            m.put("signatureHash", signatureHash);
            m.put("validatedByName", validatedByName);
            return m;
        }
    }

    private Snapshot asSnapshot(String raw) {
        if (raw == null) return null;
        JsonNode n = json.readTree(raw);
        if (n == null || !n.isObject() || !n.has("freelancerName")) return null;
        return new Snapshot(text(n, "freelancerName"), text(n, "company"), text(n, "missionName"), text(n, "poNumber"),
                text(n, "managerName"), text(n, "currency"), text(n, "signatureHash"), text(n, "validatedByName"));
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asString();
    }

    /** Contenu tel qu'il s'afficherait aujourd'hui ; empreinte de la signature = SHA-256 de son encodage base64. */
    private Snapshot liveSnapshot(Row row, String signatureKey) {
        String hash = signatureKey == null ? null : storage.get(signatureKey)
                .map(bytes -> AuthCodes.sha256Hex(Base64.getEncoder().encodeToString(bytes))).orElse(null);
        return new Snapshot(row.freelancerName(), row.company(), row.missionName(), row.poNumber(), row.managerName(),
                row.currency(), hash, row.validatedByName());
    }

    List<SealedDocument.Day> days(String timesheetId) {
        return jdbc.sql("""
                SELECT date, "workHalfDays", "absenceHalfDays", half::text AS half, "overtimeHours", "onCall", comment,
                       "exceptionReason"
                  FROM "TimesheetDay" WHERE "timesheetId" = :id ORDER BY date ASC
                """).param("id", timesheetId)
                .query((rs, i) -> new SealedDocument.Day(rs.getObject("date", LocalDate.class), rs.getInt("workHalfDays"),
                        rs.getInt("absenceHalfDays"), rs.getString("half"), rs.getInt("overtimeHours"),
                        rs.getBoolean("onCall"), rs.getString("comment"), rs.getString("exceptionReason"))).list();
    }

    private SealedDocument toDocument(Row row, Snapshot override) {
        boolean frozen = FROZEN.contains(row.status());
        String signatureKey = frozen ? row.signatureKey() : row.currentSignatureKey();
        Snapshot snap = override != null ? override
                : Optional.ofNullable(frozen ? asSnapshot(row.snapshot()) : null).orElseGet(() -> liveSnapshot(row, signatureKey));
        SealedDocument.Rates rates = frozen && row.dailyRateCents() != null
                ? new SealedDocument.Rates(row.dailyRateCents(), nz(row.overtimeHourlyRateCents()), nz(row.onCallRateCents()))
                : new SealedDocument.Rates(row.contractDailyRateCents(), row.contractOvertimeHourlyRateCents(), row.contractOnCallRateCents());
        List<SealedDocument.Day> days = days(row.id());
        SealedDocument.Totals totals;
        if (frozen) {
            totals = new SealedDocument.Totals(row.totalWorkHalfDays(), row.totalAbsenceHalfDays(), row.totalOvertimeHours(),
                    row.totalOnCall(), row.totalAmountCents());
        } else {
            Rules.Totals t = Rules.computeTotals(days.stream().map(Sealer::rule).toList(),
                    new com.freelancehub.referential.Assignment.Rates(rates.dailyRateCents(), rates.overtimeHourlyRateCents(), rates.onCallRateCents()));
            totals = new SealedDocument.Totals(t.workHalfDays(), t.absenceHalfDays(), t.overtimeHours(), t.onCall(), t.amountCents());
        }
        YearMonth month = YearMonth.from(row.month());
        List<SealedDocument.HolidayLabel> hol = new ArrayList<>();
        for (Holiday h : holidays.forMonth(row.country(), month)) hol.add(new SealedDocument.HolidayLabel(h.date(), h.label()));
        return new SealedDocument(row.id(), row.status(), month.getYear(), month.getMonthValue(), snap.freelancerName(),
                snap.company(), snap.missionName(), snap.poNumber(), snap.managerName(), snap.currency(), snap.signatureHash(),
                snap.validatedByName(), rates, totals, days, hol, frozen ? row.submittedAt() : null, row.validatedAt(),
                frozen ? row.authCode() : null, signatureKey);
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    static Rules.Day rule(SealedDocument.Day d) {
        return new Rules.Day(d.date(), d.workHalfDays(), d.absenceHalfDays(), d.half(), d.overtimeHours(), d.onCall(),
                d.comment(), d.exceptionReason());
    }

    /** Contenu couvert par l'empreinte : tout ce qui figure sur le document, sauf le statut. */
    static SealedContent content(SealedDocument doc) {
        return new SealedContent(doc.id(), doc.status(), doc.year(), doc.month1(), doc.freelancerName(), doc.company(),
                doc.missionName(), doc.poNumber(), doc.currency(),
                new SealedContent.Rates(doc.rates().dailyRateCents(), doc.rates().overtimeHourlyRateCents(), doc.rates().onCallRateCents()),
                new SealedContent.Totals(doc.totals().workHalfDays(), doc.totals().absenceHalfDays(), doc.totals().overtimeHours(),
                        doc.totals().onCall(), doc.totals().amountCents()),
                doc.days().stream().map(d -> new SealedContent.Day(d.date().toString(), d.workHalfDays(), d.absenceHalfDays(),
                        d.half(), d.overtimeHours(), d.onCall(), d.exceptionReason())).toList(),
                doc.signatureKey(), doc.signatureHash(), doc.validatedAt(), doc.validatedByName());
    }

    String currentSecret() {
        if (secret.length() < Secrets.MIN_LENGTH)
            throw new IllegalStateException("freelancehub.auth-code.secret absent ou trop court (32 caractères minimum)");
        return secret;
    }

    List<String> secrets() {
        List<String> all = new ArrayList<>();
        all.add(currentSecret());
        all.addAll(previous);
        return all;
    }

    /**
     * Fige le contenu (si besoin) et enregistre le code d'un CRA soumis ou validé, ligne verrouillée (FOR UPDATE).
     * {@code onlyIfUnsealed} : scellement à la volée des CRA antérieurs. Renvoie le code, ou vide si non figé.
     */
    @Transactional
    public Optional<String> seal(String id, boolean onlyIfUnsealed) {
        jdbc.sql("SELECT id FROM \"Timesheet\" WHERE id = :id FOR UPDATE").param("id", id).query(String.class).single();
        Row row = jdbc.sql(SELECT + " WHERE t.id = :id").param("id", id).query(Sealer::map).single();
        if (!FROZEN.contains(row.status())) return Optional.empty();
        if (onlyIfUnsealed && row.authCode() != null) return Optional.of(row.authCode());
        Snapshot base = Optional.ofNullable(asSnapshot(row.snapshot())).orElseGet(() -> liveSnapshot(row, row.signatureKey()));
        Snapshot snapshot = new Snapshot(base.freelancerName(), base.company(), base.missionName(), base.poNumber(),
                base.managerName(), base.currency(), base.signatureHash(),
                "VALIDATED".equals(row.status()) ? row.validatedByName() : null);
        SealedDocument doc = toDocument(row, snapshot);
        CodeInput input = CodeInput.of(content(doc));
        String code = AuthCodes.compute(input, currentSecret());
        jdbc.sql("""
                UPDATE "Timesheet" SET snapshot = CAST(:snapshot AS jsonb), "authCode" = :code, "contentHash" = :hash,
                       "submittedCode" = CASE WHEN status = 'SUBMITTED' THEN :code ELSE "submittedCode" END,
                       "updatedAt" = now()
                 WHERE id = :id
                """).param("snapshot", json.writeValueAsString(snapshot.toJson())).param("code", code)
                .param("hash", input.contentHash()).param("id", id).update();
        return Optional.of(code);
    }

    /** Périmètre des documents ({@code documentScope}). */
    static String documentScope(CurrentUser user) {
        if (user.role() == Role.FREELANCE) return "fu.id = :scopeUser";
        if (user.role() == Role.MANAGER) return "m.\"managerId\" = :scopeUser AND t.status <> 'DRAFT'";
        if (user.role() == Role.ADMIN || user.role() == Role.FINANCE) return "t.status <> 'DRAFT'";
        return "FALSE";
    }

    @Override
    @Transactional
    public Optional<SealedDocument> load(CurrentUser user, String timesheetId) {
        Optional<Row> row = jdbc.sql(SELECT + " WHERE t.id = :id AND " + documentScope(user))
                .param("id", timesheetId).param("scopeUser", user.id()).query(Sealer::map).optional();
        if (row.isEmpty()) return Optional.empty();
        if (FROZEN.contains(row.get().status()) && row.get().authCode() == null) {
            seal(timesheetId, true);
            row = jdbc.sql(SELECT + " WHERE t.id = :id").param("id", timesheetId).query(Sealer::map).optional();
        }
        return row.map(r -> toDocument(r, null));
    }

    @Override
    @Transactional(readOnly = true)
    public List<SealedDocument> month(CurrentUser user, YearMonth month) {
        return jdbc.sql(SELECT + " WHERE t.month = :month AND t.status IN ('SUBMITTED', 'VALIDATED') AND " + documentScope(user)
                        + " ORDER BY m.name ASC, fu.name ASC")
                .param("month", month.atDay(1)).param("scopeUser", user.id()).query(Sealer::map).list()
                .stream().map(r -> toDocument(r, null)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Verification> verify(String code) {
        Optional<Row> current = jdbc.sql(SELECT + " WHERE t.\"authCode\" = :code").param("code", code).query(Sealer::map).optional();
        if (current.isPresent() && FROZEN.contains(current.get().status())) {
            SealedDocument doc = toDocument(current.get(), null);
            boolean intact = AuthCodes.isValid(CodeInput.of(content(doc)), code, secrets());
            return Optional.of(new Verification("current", doc, intact));
        }
        Optional<Row> superseded = jdbc.sql(SELECT + " WHERE t.\"submittedCode\" = :code").param("code", code).query(Sealer::map).optional();
        if (superseded.isPresent() && "VALIDATED".equals(superseded.get().status()))
            return Optional.of(new Verification("superseded", toDocument(superseded.get(), null), true));
        return Optional.empty();
    }

    /** Code attendu d'un CRA figé d'après la base, sans écriture (golden test sur codes réels). */
    @Transactional(readOnly = true)
    public Optional<Boolean> storedCodeMatches(String id) {
        Row row = jdbc.sql(SELECT + " WHERE t.id = :id").param("id", id).query(Sealer::map).single();
        if (row.authCode() == null || !FROZEN.contains(row.status())) return Optional.empty();
        return Optional.of(AuthCodes.isValid(CodeInput.of(content(toDocument(row, null))), row.authCode(), secrets()));
    }

}
