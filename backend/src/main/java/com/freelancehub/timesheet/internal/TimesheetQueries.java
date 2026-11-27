package com.freelancehub.timesheet.internal;

import com.freelancehub.absence.Absences;
import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.calendar.Holiday;
import com.freelancehub.calendar.Holidays;
import com.freelancehub.compliance.Signatures;
import com.freelancehub.referential.Assignment;
import com.freelancehub.referential.Referential;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Role;
import com.freelancehub.timesheet.SealedDocument;
import com.freelancehub.timesheet.Timesheets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Lectures du CRA (portage de {@code queries/cra-editor.ts}, {@code cra.ts}, {@code validation.ts}, {@code timesheets.ts}). */
@Service
@Transactional(readOnly = true)
class TimesheetQueries implements Timesheets {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Referential referential;
    private final Holidays holidays;
    private final Absences absences;
    private final Signatures signatures;
    private final Sealer sealer;

    TimesheetQueries(JdbcClient jdbc, JsonMapper json, Referential referential, Holidays holidays, Absences absences,
                     Signatures signatures, Sealer sealer) {
        this.jdbc = jdbc;
        this.json = json;
        this.referential = referential;
        this.holidays = holidays;
        this.absences = absences;
        this.signatures = signatures;
        this.sealer = sealer;
    }

    /** Périmètre de la validation ({@code timesheetScope}) ; alias {@code t} (Timesheet) et {@code m} (Mission). */
    static String timesheetScope(CurrentUser user) {
        if (user.role() == Role.MANAGER) return "m.\"managerId\" = :scopeUser";
        if (user.role() == Role.ADMIN || user.role() == Role.FINANCE) return "(TRUE OR :scopeUser IS NULL)";
        return "(FALSE AND :scopeUser IS NULL)";
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    /** Demi-journées restantes sur le BC, hors CRA courant (seuls les CRA soumis ou validés consomment). */
    long poRemainingHalfDays(String poId, int budgetHalfDays, String excludeTimesheetId) {
        long used = jdbc.sql("""
                SELECT coalesce(sum("totalWorkHalfDays"), 0) FROM "Timesheet"
                 WHERE "purchaseOrderId" = :po AND status IN ('SUBMITTED', 'VALIDATED') AND id <> :exclude
                """).param("po", poId).param("exclude", excludeTimesheetId == null ? "" : excludeTimesheetId)
                .query(Long.class).single();
        return budgetHalfDays - used;
    }

    // ---------- Écran de saisie ----------

    record Choice(String poId, String label) {}

    record Nav(String prev, String next) {}

    record EditorBody(String ownerId, String timesheetId, String poId, String missionName, String poNumber, String currency,
                      Assignment.Rates rates, boolean mixedRates, List<Assignment.Period> periods, boolean future,
                      List<Holiday> holidays, List<LocalDate> declaredAbsences, long poRemainingHalfDays, String status,
                      Integer version, String rejectionReason, Instant submittedAt, Instant validatedAt,
                      List<SealedDocument.Day> days) {}

    record Editor(int year, int month1, Nav nav, List<Choice> choices, Map<String, Long> signature, EditorBody editor) {}

    Optional<Editor> editor(YearMonth month, String poId) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE);
        if (user.freelancerId() == null) return Optional.empty();
        String freelancerId = user.freelancerId();
        LocalDate today = BusinessCalendar.today();
        Map<String, Long> signature = signatures.uploadedAt(freelancerId).map(t -> Map.of("version", t.toEpochMilli())).orElse(null);
        List<Assignment> assignments = referential.assignmentsForMonth(freelancerId, month);
        YearMonth current = YearMonth.from(today);
        Optional<Referential.ContractSpan> span = referential.contractSpan(freelancerId);
        YearMonth min = span.map(s -> YearMonth.from(s.firstStart())).orElse(null);
        YearMonth maxContract = span.map(s -> YearMonth.from(s.lastEnd())).orElse(null);
        YearMonth max = maxContract != null && maxContract.isBefore(current) ? maxContract : current;
        YearMonth prev = month.minusMonths(1);
        YearMonth next = month.plusMonths(1);
        Nav nav = new Nav(min != null && !prev.isBefore(min) ? prev.toString() : null, !next.isAfter(max) ? next.toString() : null);
        List<Choice> choices = assignments.stream().map(a -> new Choice(a.poId(), a.missionName() + " · " + a.poNumber())).toList();
        Assignment a = assignments.stream().filter(x -> x.poId().equals(poId)).findFirst()
                .orElse(assignments.isEmpty() ? null : assignments.getFirst());
        if (a == null) return Optional.of(new Editor(month.getYear(), month.getMonthValue(), nav, choices, signature, null));

        record Ts(String id, String status, int version, String rejectionReason, Instant submittedAt, Instant validatedAt,
                  Integer daily, Integer overtime, Integer onCall) {}
        Optional<Ts> ts = jdbc.sql("""
                SELECT id, status::text AS status, version, "rejectionReason", "submittedAt", "validatedAt",
                       "dailyRateCents", "overtimeHourlyRateCents", "onCallRateCents"
                  FROM "Timesheet" WHERE "freelancerId" = :f AND "purchaseOrderId" = :po AND month = :month
                """).param("f", freelancerId).param("po", a.poId()).param("month", month.atDay(1))
                .query((rs, i) -> new Ts(rs.getString("id"), rs.getString("status"), rs.getInt("version"),
                        rs.getString("rejectionReason"), instant(rs, "submittedAt"), instant(rs, "validatedAt"),
                        (Integer) rs.getObject("dailyRateCents"), (Integer) rs.getObject("overtimeHourlyRateCents"),
                        (Integer) rs.getObject("onCallRateCents"))).optional();

        List<Holiday> hol = holidays.forMonth(a.country(), month);
        Set<LocalDate> holidaySet = new TreeSet<>();
        hol.forEach(h -> holidaySet.add(h.date()));
        long remaining = poRemainingHalfDays(a.poId(), a.poBudgetHalfDays(), ts.map(Ts::id).orElse(null));
        // Jours ouvrés couverts par une absence déclarée, dans la période saisissable.
        TreeSet<LocalDate> declared = new TreeSet<>();
        for (Absences.Range r : absences.declaredInMonth(freelancerId, month)) {
            for (LocalDate d : BusinessCalendar.monthDates(month)) {
                if (!d.isBefore(r.start()) && !d.isAfter(r.end()) && !BusinessCalendar.isWeekend(d) && !holidaySet.contains(d)
                        && Rules.inPeriod(d, a.periods())) declared.add(d);
            }
        }
        boolean snapshot = ts.isPresent() && Sealer.FROZEN.contains(ts.get().status()) && ts.get().daily() != null;
        Assignment.Rates rates = snapshot
                ? new Assignment.Rates(ts.get().daily(), nz(ts.get().overtime()), nz(ts.get().onCall()))
                : a.rates();
        EditorBody body = new EditorBody(user.id(), ts.map(Ts::id).orElse(null), a.poId(), a.missionName(), a.poNumber(),
                a.currency(), rates, a.mixedRates(), a.periods(), month.isAfter(current), hol, new ArrayList<>(declared),
                remaining, ts.map(Ts::status).orElse("DRAFT"), ts.map(Ts::version).orElse(null),
                ts.map(Ts::rejectionReason).orElse(null), ts.map(Ts::submittedAt).orElse(null),
                ts.map(Ts::validatedAt).orElse(null), ts.map(t -> sealer.days(t.id())).orElse(List.of()));
        return Optional.of(new Editor(month.getYear(), month.getMonthValue(), nav, choices, signature, body));
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    // ---------- Historique du freelance (/cra) ----------

    record Row(String id, String purchaseOrderId, LocalDate month, String status, int totalWorkHalfDays,
               int totalOvertimeHours, int totalOnCall, long totalAmountCents, String freelancerName, String poNumber,
               String missionName, Instant submittedAt) {}

    private static final String ROW_SELECT = """
            SELECT t.id, t."purchaseOrderId", t.month, t.status::text AS status, t."totalWorkHalfDays",
                   t."totalOvertimeHours", t."totalOnCall", t."totalAmountCents", fu.name AS "freelancerName",
                   po.number AS "poNumber", m.name AS "missionName", t."submittedAt"
              FROM "Timesheet" t JOIN "Freelancer" f ON f.id = t."freelancerId" JOIN "User" fu ON fu.id = f."userId"
              JOIN "PurchaseOrder" po ON po.id = t."purchaseOrderId" JOIN "Mission" m ON m.id = po."missionId"
            """;

    private static Row row(ResultSet rs, int i) throws SQLException {
        return new Row(rs.getString("id"), rs.getString("purchaseOrderId"), rs.getObject("month", LocalDate.class),
                rs.getString("status"), rs.getInt("totalWorkHalfDays"), rs.getInt("totalOvertimeHours"),
                rs.getInt("totalOnCall"), rs.getLong("totalAmountCents"), rs.getString("freelancerName"),
                rs.getString("poNumber"), rs.getString("missionName"), instant(rs, "submittedAt"));
    }

    /** CRA visibles : les siens pour un freelance, le périmètre pour les autres (50 derniers). */
    List<Row> list() {
        CurrentUser user = CurrentUser.get();
        String where = user.role() == Role.FREELANCE ? "fu.id = :scopeUser" : timesheetScope(user);
        return jdbc.sql(ROW_SELECT + " WHERE " + where + " ORDER BY t.month DESC LIMIT 50")
                .param("scopeUser", user.id()).query(TimesheetQueries::row).list();
    }

    // ---------- File de validation ----------

    static final Map<String, List<String>> FILTERS = Map.of(
            "SUBMITTED", List.of("SUBMITTED"), "VALIDATED", List.of("VALIDATED"), "REJECTED", List.of("REJECTED"),
            "ALL", List.of("SUBMITTED", "VALIDATED", "REJECTED"));
    static final int QUEUE_LIMIT = 200;

    private static CurrentUser viewer() {
        return CurrentUser.get().require(Role.MANAGER, Role.ADMIN, Role.FINANCE);
    }

    Map<String, Integer> counts() {
        CurrentUser user = viewer();
        Map<String, Integer> by = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT t.status::text AS status, count(*)::int AS n FROM "Timesheet" t
                  JOIN "PurchaseOrder" po ON po.id = t."purchaseOrderId" JOIN "Mission" m ON m.id = po."missionId"
                 WHERE %s GROUP BY t.status
                """.formatted(timesheetScope(user))).param("scopeUser", user.id())
                .query((rs, i) -> by.put(rs.getString("status"), rs.getInt("n"))).list();
        int s = by.getOrDefault("SUBMITTED", 0), v = by.getOrDefault("VALIDATED", 0), r = by.getOrDefault("REJECTED", 0);
        Map<String, Integer> out = new LinkedHashMap<>();
        out.put("SUBMITTED", s);
        out.put("VALIDATED", v);
        out.put("REJECTED", r);
        out.put("ALL", s + v + r);
        return out;
    }

    List<Row> queue(String filter) {
        CurrentUser user = viewer();
        List<String> statuses = FILTERS.getOrDefault(filter, FILTERS.get("SUBMITTED"));
        String order = "SUBMITTED".equals(filter) || !FILTERS.containsKey(filter)
                ? "t.\"submittedAt\" ASC NULLS LAST, t.id ASC" : "t.month DESC, t.\"submittedAt\" DESC NULLS FIRST";
        return jdbc.sql(ROW_SELECT + " WHERE t.status::text IN (:statuses) AND " + timesheetScope(user)
                        + " ORDER BY " + order + " LIMIT " + QUEUE_LIMIT)
                .param("statuses", statuses).param("scopeUser", user.id()).query(TimesheetQueries::row).list();
    }

    /** CRA en attente de validation dans le périmètre (badge de la barre latérale). */
    int pendingCount() {
        CurrentUser user = CurrentUser.get();
        if (user.role() == Role.FREELANCE) return 0;
        return jdbc.sql("""
                SELECT count(*)::int FROM "Timesheet" t JOIN "PurchaseOrder" po ON po.id = t."purchaseOrderId"
                  JOIN "Mission" m ON m.id = po."missionId" WHERE t.status = 'SUBMITTED' AND %s
                """.formatted(timesheetScope(user))).param("scopeUser", user.id()).query(Integer.class).single();
    }

    // ---------- Détail pour la validation ----------

    record HistoryEntry(String id, String action, String actorName, Instant at, String reason) {}

    record Review(String id, String status, int version, int year, int month1, String freelancerName, String missionName,
                  String poNumber, String rejectionReason, Integer dailyRateCents, int totalWorkHalfDays,
                  int totalOvertimeHours, long totalAmountCents, List<SealedDocument.Day> days, List<Holiday> holidays,
                  List<Assignment.Period> periods, List<Rules.AttentionPoint> points, List<HistoryEntry> history) {}

    Optional<Review> review(String id) {
        return review(viewer(), id);
    }

    Optional<Review> review(CurrentUser user, String id) {
        record Ts(String id, LocalDate month, String status, int version, Instant submittedAt, String rejectionReason,
                  Integer daily, int work, int overtime, long amount, String freelancerId, String freelancerName,
                  String poId, String poNumber, int budget, String missionName, String country) {}
        Optional<Ts> found = jdbc.sql("""
                SELECT t.id, t.month, t.status::text AS status, t.version, t."submittedAt", t."rejectionReason",
                       t."dailyRateCents", t."totalWorkHalfDays", t."totalOvertimeHours", t."totalAmountCents",
                       t."freelancerId", fu.name AS "freelancerName", po.id AS "poId", po.number, po."budgetHalfDays",
                       m.name AS "missionName", m.country
                  FROM "Timesheet" t JOIN "Freelancer" f ON f.id = t."freelancerId" JOIN "User" fu ON fu.id = f."userId"
                  JOIN "PurchaseOrder" po ON po.id = t."purchaseOrderId" JOIN "Mission" m ON m.id = po."missionId"
                 WHERE t.id = :id AND t.status <> 'DRAFT' AND
                """ + timesheetScope(user)).param("id", id).param("scopeUser", user.id())
                .query((rs, i) -> new Ts(rs.getString("id"), rs.getObject("month", LocalDate.class), rs.getString("status"),
                        rs.getInt("version"), instant(rs, "submittedAt"), rs.getString("rejectionReason"),
                        (Integer) rs.getObject("dailyRateCents"), rs.getInt("totalWorkHalfDays"), rs.getInt("totalOvertimeHours"),
                        rs.getLong("totalAmountCents"), rs.getString("freelancerId"), rs.getString("freelancerName"),
                        rs.getString("poId"), rs.getString("number"), rs.getInt("budgetHalfDays"), rs.getString("missionName"),
                        rs.getString("country"))).optional();
        if (found.isEmpty()) return Optional.empty();
        Ts ts = found.get();
        YearMonth month = YearMonth.from(ts.month());
        List<Holiday> hol = holidays.forMonth(ts.country(), month);
        Set<LocalDate> holidaySet = new TreeSet<>();
        hol.forEach(h -> holidaySet.add(h.date()));
        long consumedOthers = jdbc.sql("""
                SELECT coalesce(sum("totalWorkHalfDays"), 0) FROM "Timesheet"
                 WHERE "purchaseOrderId" = :po AND status IN ('SUBMITTED', 'VALIDATED') AND id <> :id
                """).param("po", ts.poId()).param("id", ts.id()).query(Long.class).single();
        Long previous = jdbc.sql("""
                SELECT "totalAmountCents" FROM "Timesheet"
                 WHERE "freelancerId" = :f AND "purchaseOrderId" = :po AND month = :month AND status IN ('SUBMITTED', 'VALIDATED')
                """).param("f", ts.freelancerId()).param("po", ts.poId()).param("month", month.minusMonths(1).atDay(1))
                .query(Long.class).optional().orElse(null);
        List<HistoryEntry> history = jdbc.sql("""
                SELECT a.id, a.action, a."createdAt", a.payload::text AS payload, u.name AS "actorName"
                  FROM "AuditLog" a LEFT JOIN "User" u ON u.id = a."actorId"
                 WHERE a.entity = 'Timesheet' AND a."entityId" = :id ORDER BY a."createdAt" DESC LIMIT 20
                """).param("id", ts.id())
                .query((rs, i) -> new HistoryEntry(rs.getString("id"), rs.getString("action"), rs.getString("actorName"),
                        instant(rs, "createdAt"), "REJECT".equals(rs.getString("action")) ? reasonOf(rs.getString("payload")) : null))
                .list();
        List<Assignment.Period> periods = referential.assignmentsForMonth(ts.freelancerId(), month).stream()
                .filter(a -> a.poId().equals(ts.poId())).findFirst().map(Assignment::periods)
                .orElse(List.of(new Assignment.Period(month.atDay(1), month.atEndOfMonth())));
        LocalDate submittedOn = ts.submittedAt() == null ? null
                : ts.submittedAt().atZone(BusinessCalendar.BUSINESS_ZONE).toLocalDate();
        List<SealedDocument.Day> days = sealer.days(ts.id());
        List<Rules.AttentionPoint> points = Rules.attentionPoints(month, days.stream().map(Sealer::rule).toList(), holidaySet,
                periods, submittedOn, consumedOthers, ts.budget(), previous, ts.amount());
        return Optional.of(new Review(ts.id(), ts.status(), ts.version(), month.getYear(), month.getMonthValue(),
                ts.freelancerName(), ts.missionName(), ts.poNumber(), ts.rejectionReason(), ts.daily(), ts.work(),
                ts.overtime(), ts.amount(), days, hol, periods, points, history));
    }

    // ---------- API Timesheets (e-mails, relances) ----------

    @Override
    public Optional<TimesheetRef> find(String timesheetId) {
        return jdbc.sql("SELECT id, \"freelancerId\", \"purchaseOrderId\", month FROM \"Timesheet\" WHERE id = :id")
                .param("id", timesheetId)
                .query((rs, i) -> new TimesheetRef(rs.getString(1), rs.getString(2), rs.getString(3),
                        YearMonth.from(rs.getObject(4, LocalDate.class))))
                .optional();
    }

    @Override
    public Set<Lodged> lodged(YearMonth month) {
        return jdbc.sql("""
                SELECT "freelancerId", "purchaseOrderId" FROM "Timesheet"
                 WHERE month = :month AND status IN ('SUBMITTED', 'VALIDATED')
                """).param("month", month.atDay(1))
                .query((rs, i) -> new Lodged(rs.getString(1), rs.getString(2))).stream()
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public List<PersonalData> personalData(String freelancerId) {
        CurrentUser.get().requirePersonalDataOf(freelancerId, null);
        // Mêmes lectures que Prisma : CRA par mois croissant, numéro des BC, jours par date croissante.
        record T(String id, LocalDate month, String status, Integer daily, Integer overtime, Integer onCall, int absence,
                 Instant submittedAt, Instant validatedAt, String reason, int work, int overtimeHours, int onCallCount,
                 int amount, String authCode, String poId) {}
        List<T> rows = jdbc.sql("""
                SELECT id, month, status::text AS status, "dailyRateCents", "overtimeHourlyRateCents", "onCallRateCents",
                       "totalAbsenceHalfDays", "submittedAt", "validatedAt", "rejectionReason", "totalWorkHalfDays",
                       "totalOvertimeHours", "totalOnCall", "totalAmountCents", "authCode", "purchaseOrderId"
                  FROM "Timesheet" WHERE "freelancerId" = :id ORDER BY month ASC
                """).param("id", freelancerId)
                .query((rs, i) -> new T(rs.getString("id"), rs.getObject("month", LocalDate.class), rs.getString("status"),
                        (Integer) rs.getObject("dailyRateCents"), (Integer) rs.getObject("overtimeHourlyRateCents"),
                        (Integer) rs.getObject("onCallRateCents"), rs.getInt("totalAbsenceHalfDays"),
                        instant(rs, "submittedAt"), instant(rs, "validatedAt"), rs.getString("rejectionReason"),
                        rs.getInt("totalWorkHalfDays"), rs.getInt("totalOvertimeHours"), rs.getInt("totalOnCall"),
                        rs.getInt("totalAmountCents"), rs.getString("authCode"), rs.getString("purchaseOrderId"))).list();
        if (rows.isEmpty()) return List.of();
        Map<String, String> numbers = new LinkedHashMap<>();
        jdbc.sql("SELECT id, number FROM \"PurchaseOrder\" WHERE id IN (:ids)")
                .param("ids", rows.stream().map(T::poId).distinct().toList())
                .query((rs, i) -> Map.entry(rs.getString(1), rs.getString(2))).list()
                .forEach(e -> numbers.put(e.getKey(), e.getValue()));
        Map<String, List<Timesheets.Day>> days = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT "timesheetId", date, "workHalfDays", "absenceHalfDays", half::text AS half, "overtimeHours", "onCall",
                       comment, "exceptionReason"
                  FROM "TimesheetDay" WHERE "timesheetId" IN (:ids) ORDER BY date ASC
                """).param("ids", rows.stream().map(T::id).toList())
                .query((rs, i) -> Map.entry(rs.getString("timesheetId"), new Timesheets.Day(rs.getObject("date", LocalDate.class),
                        rs.getInt("workHalfDays"), rs.getInt("absenceHalfDays"), rs.getString("half"),
                        rs.getInt("overtimeHours"), rs.getBoolean("onCall"), rs.getString("comment"),
                        rs.getString("exceptionReason")))).list()
                .forEach(e -> days.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        return rows.stream().map(t -> new PersonalData(t.id(), t.month(), t.status(), t.daily(), t.overtime(), t.onCall(),
                t.absence(), t.submittedAt(), t.validatedAt(), t.reason(), t.work(), t.overtimeHours(), t.onCallCount(),
                t.amount(), t.authCode(), numbers.get(t.poId()), List.copyOf(days.getOrDefault(t.id(), List.of()))))
                .toList();
    }

    private String reasonOf(String payload) {
        if (payload == null) return null;
        JsonNode n = json.readTree(payload);
        JsonNode r = n == null ? null : n.get("reason");
        return r != null && r.isString() ? r.asString() : null;
    }

}
