package com.freelancehub.timesheet.internal;

import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.calendar.Holidays;
import com.freelancehub.compliance.Signatures;
import com.freelancehub.referential.Assignment;
import com.freelancehub.referential.Referential;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Ids;
import com.freelancehub.shared.Role;
import com.freelancehub.timesheet.TimesheetEvents;
import com.freelancehub.timesheet.internal.Rules.Day;
import com.freelancehub.timesheet.internal.Rules.Issue;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Écritures du CRA (portage de {@code cra/actions.ts} et {@code validation/actions.ts}) : brouillon avec verrou
 * optimiste et rejeu idempotent, soumission (gel des taux et totaux, scellement), décisions du manager.
 */
@Service
class TimesheetService {

    static final Set<String> EDITABLE = Set.of("DRAFT", "REJECTED");
    static final int BULK_LIMIT = 300;

    private final JdbcClient jdbc;
    private final Referential referential;
    private final Holidays holidays;
    private final Signatures signatures;
    private final Sealer sealer;
    private final TimesheetQueries queries;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;

    TimesheetService(JdbcClient jdbc, Referential referential, Holidays holidays, Signatures signatures, Sealer sealer,
                     TimesheetQueries queries, ApplicationEventPublisher events, PlatformTransactionManager txm) {
        this.jdbc = jdbc;
        this.referential = referential;
        this.holidays = holidays;
        this.signatures = signatures;
        this.sealer = sealer;
        this.queries = queries;
        this.events = events;
        this.tx = new TransactionTemplate(txm);
    }

    // ---------- Contexte ----------

    record Context(String freelancerId, Assignment assignment, YearMonth month) {}

    /** Imputation (BC) du freelance connecté sur le mois : il ne touche qu'à ses propres CRA. */
    Context resolve(CurrentUser user, String poId, YearMonth month) {
        if (user.freelancerId() == null) throw new ApiException.NotFound();
        Assignment a = referential.assignmentsForMonth(user.freelancerId(), month).stream()
                .filter(x -> x.poId().equals(poId)).findFirst().orElseThrow(ApiException.NotFound::new);
        return new Context(user.freelancerId(), a, month);
    }

    static ApiException invalid(List<Issue> issues) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Issue i : issues) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", i.code());
            if (i.date() != null) m.put("date", i.date().toString());
            if (i.count() != null) m.put("count", i.count());
            out.add(m);
        }
        return new ApiException.TimesheetInvalid(out);
    }

    /** Normalisation de la saisie : textes rognés (vides → null), journées vides retirées, demi-journée AM par défaut. */
    static List<Day> normalize(List<Day> input) {
        List<Day> out = new ArrayList<>();
        for (Day d : input) {
            Day t = new Day(d.date(), d.workHalfDays(), d.absenceHalfDays(), d.half(), d.overtimeHours(), d.onCall(),
                    Rules.blank(d.comment()) ? null : d.comment().trim(),
                    Rules.blank(d.exceptionReason()) ? null : d.exceptionReason().trim());
            if (Rules.isBlank(t)) continue;
            out.add(new Day(t.date(), t.workHalfDays(), t.absenceHalfDays(),
                    t.workHalfDays() == 1 ? (t.half() == null ? "AM" : t.half()) : null,
                    t.overtimeHours(), t.onCall(), t.comment(), t.exceptionReason()));
        }
        return out;
    }

    record Head(String id, int version, String status) {}

    Optional<Head> head(String freelancerId, String poId, YearMonth month) {
        return jdbc.sql("""
                SELECT id, version, status::text AS status FROM "Timesheet"
                 WHERE "freelancerId" = :f AND "purchaseOrderId" = :po AND month = :month
                """).param("f", freelancerId).param("po", poId).param("month", month.atDay(1))
                .query((rs, i) -> new Head(rs.getString("id"), rs.getInt("version"), rs.getString("status"))).optional();
    }

    List<Day> storedDays(String timesheetId) {
        return sealer.days(timesheetId).stream().map(Sealer::rule).toList();
    }

    // ---------- Brouillon ----------

    record Saved(Integer version, Instant savedAt) {}

    /**
     * Autosave du brouillon : remplace l'ensemble des journées. {@code version} null : CRA pas encore créé.
     * 404 hors imputation, 400 contrôles bloquants, 409 verrouillé, 412 version périmée.
     */
    Saved saveDraft(String poId, YearMonth month, Integer version, List<Day> rawDays) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE);
        Context ctx = resolve(user, poId, month);
        List<Day> days = normalize(rawDays);
        Set<LocalDate> hol = holidays.datesForMonth(ctx.assignment().country(), month);
        Rules.Check check = Rules.checkSubmission(days, month, hol, ctx.assignment().periods(), false, null,
                Long.MAX_VALUE, BusinessCalendar.today());
        List<Issue> hard = check.errors().stream().filter(i -> Rules.HARD_ISSUES.contains(i.code())).toList();
        if (!hard.isEmpty()) throw invalid(hard);
        Assignment.Rates rates = ctx.assignment().rates();
        Rules.Totals totals = Rules.computeTotals(days, rates);
        try {
            return tx.execute(status -> writeDraft(user, ctx, version, days, totals));
        } catch (DuplicateKeyException e) {
            throw new ApiException.VersionMismatch();
        }
    }

    private Saved writeDraft(CurrentUser user, Context ctx, Integer version, List<Day> days, Rules.Totals totals) {
        Optional<Head> existing = head(ctx.freelancerId(), ctx.assignment().poId(), ctx.month());
        Head ts;
        if (existing.isEmpty()) {
            if (version != null) throw new ApiException.VersionMismatch();
            if (days.isEmpty()) return new Saved(null, Instant.now());
            String id = Ids.newId();
            jdbc.sql("""
                    INSERT INTO "Timesheet" (id, "freelancerId", "purchaseOrderId", "contractId", month, "updatedAt")
                    VALUES (:id, :f, :po, :c, :month, now())
                    """).param("id", id).param("f", ctx.freelancerId()).param("po", ctx.assignment().poId())
                    .param("c", ctx.assignment().contractId()).param("month", ctx.month().atDay(1)).update();
            events.publishEvent(new TimesheetEvents.TimesheetCreated(user.id(), id));
            ts = new Head(id, 0, "DRAFT");
        } else {
            ts = existing.get();
            if (!EDITABLE.contains(ts.status())) throw new ApiException.Locked("CRA verrouillé : il a été soumis ou validé.");
            if (version == null || ts.version() != version) {
                // Réponse perdue alors que l'écriture avait abouti : même contenu, ancienne version. Pas un conflit.
                if (version != null && ts.version() == version + 1
                        && Rules.fingerprint(storedDays(ts.id())).equals(Rules.fingerprint(days)))
                    return new Saved(ts.version(), Instant.now());
                throw new ApiException.VersionMismatch();
            }
        }
        int updated = jdbc.sql("""
                UPDATE "Timesheet" SET version = version + 1, "contractId" = :c, "totalWorkHalfDays" = :w,
                       "totalAbsenceHalfDays" = :a, "totalOvertimeHours" = :o, "totalOnCall" = :oc, "totalAmountCents" = :amount,
                       "updatedAt" = now()
                 WHERE id = :id AND version = :v AND status IN ('DRAFT', 'REJECTED')
                """).param("c", ctx.assignment().contractId()).param("w", totals.workHalfDays())
                .param("a", totals.absenceHalfDays()).param("o", totals.overtimeHours()).param("oc", totals.onCall())
                .param("amount", totals.amountCents()).param("id", ts.id()).param("v", ts.version()).update();
        if (updated == 0) throw new ApiException.VersionMismatch();
        jdbc.sql("DELETE FROM \"TimesheetDay\" WHERE \"timesheetId\" = :id").param("id", ts.id()).update();
        for (Day d : days) {
            jdbc.sql("""
                    INSERT INTO "TimesheetDay" (id, "timesheetId", date, "workHalfDays", "absenceHalfDays", half,
                           "overtimeHours", "onCall", comment, "exceptionReason")
                    VALUES (:id, :t, :date, :w, :a, CAST(:half AS "DayHalf"), :o, :oc, :comment, :reason)
                    """).param("id", Ids.newId()).param("t", ts.id()).param("date", d.date()).param("w", d.workHalfDays())
                    .param("a", d.absenceHalfDays()).param("half", d.half()).param("o", d.overtimeHours())
                    .param("oc", d.onCall()).param("comment", d.comment()).param("reason", d.exceptionReason()).update();
        }
        return new Saved(ts.version() + 1, Instant.now());
    }

    /** Idempotence de {@code POST /api/timesheets} : crée le CRA vide s'il n'existe pas. */
    record Created(String id, int version, boolean created) {}

    @Transactional
    Created create(String poId, YearMonth month) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE);
        Context ctx = resolve(user, poId, month);
        Optional<Head> existing = head(ctx.freelancerId(), poId, month);
        if (existing.isPresent()) return new Created(existing.get().id(), existing.get().version(), false);
        if (YearMonth.from(BusinessCalendar.today()).isBefore(month)) throw invalid(List.of(Issue.of("FUTURE_MONTH")));
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "Timesheet" (id, "freelancerId", "purchaseOrderId", "contractId", month, "updatedAt")
                VALUES (:id, :f, :po, :c, :month, now())
                """).param("id", id).param("f", ctx.freelancerId()).param("po", poId)
                .param("c", ctx.assignment().contractId()).param("month", month.atDay(1)).update();
        events.publishEvent(new TimesheetEvents.TimesheetCreated(user.id(), id));
        return new Created(id, 0, true);
    }

    /** CRA du freelance connecté par identifiant (routes par id du contrat 2.4). */
    record Key(String poId, YearMonth month) {}

    Key keyOf(String timesheetId) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE);
        return jdbc.sql("""
                SELECT "purchaseOrderId", month FROM "Timesheet" WHERE id = :id AND "freelancerId" = :f
                """).param("id", timesheetId).param("f", user.freelancerId() == null ? "" : user.freelancerId())
                .query((rs, i) -> new Key(rs.getString(1), YearMonth.from(rs.getObject(2, LocalDate.class))))
                .optional().orElseThrow(ApiException.NotFound::new);
    }

    // ---------- Soumission ----------

    /**
     * Manager à prévenir : Next.js envoie l'e-mail à partir de cet avis tant que BACKEND_NOTIFICATION n'est pas
     * « spring » ; sinon le module notification l'envoie après commit (écoute de {@code TimesheetSubmitted}).
     */
    record ManagerNotice(String to, String managerName, String mission) {}

    record Submitted(int version, String authCode, ManagerNotice notice) {}

    /** Soumission : contrôles rejoués sur la base, taux figés sous verrou, statut SUBMITTED, scellement, audit. */
    @Transactional
    Submitted submit(String poId, YearMonth month, int version) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE);
        Context ctx = resolve(user, poId, month);
        Assignment a = ctx.assignment();
        // Sérialise les soumissions d'un même BC (reste à consommer juste) ; taux relus sous verrou du contrat.
        jdbc.sql("SELECT id FROM \"PurchaseOrder\" WHERE id = :id FOR UPDATE").param("id", a.poId()).query(String.class).list();
        jdbc.sql("SELECT id FROM \"Contract\" WHERE id = :id FOR UPDATE").param("id", a.contractId()).query(String.class).list();
        Assignment.Rates rates = jdbc.sql("""
                SELECT "dailyRateCents", "overtimeHourlyRateCents", "onCallRateCents" FROM "Contract" WHERE id = :id
                """).param("id", a.contractId()).query((rs, i) -> new Assignment.Rates(rs.getInt(1), rs.getInt(2), rs.getInt(3))).single();

        Head ts = head(ctx.freelancerId(), a.poId(), month).orElseThrow(ApiException.NotFound::new);
        if (!EDITABLE.contains(ts.status())) throw new ApiException.Locked("CRA verrouillé : il a été soumis ou validé.");
        if (ts.version() != version) throw new ApiException.VersionMismatch();
        Optional<String> signature = signatures.currentKey(ctx.freelancerId());
        List<Day> days = storedDays(ts.id());
        Set<LocalDate> hol = holidays.datesForMonth(a.country(), month);
        Rules.Check check = Rules.checkSubmission(days, month, hol, a.periods(), a.mixedRates(), signature.isPresent(),
                queries.poRemainingHalfDays(a.poId(), a.poBudgetHalfDays(), ts.id()), BusinessCalendar.today());
        if (!check.errors().isEmpty()) throw invalid(check.errors());

        Rules.Totals totals = Rules.computeTotals(days, rates);
        int updated = jdbc.sql("""
                UPDATE "Timesheet" SET status = 'SUBMITTED', version = version + 1, "contractId" = :c,
                       "dailyRateCents" = :d, "overtimeHourlyRateCents" = :ot, "onCallRateCents" = :oc,
                       "totalWorkHalfDays" = :w, "totalAbsenceHalfDays" = :a, "totalOvertimeHours" = :o,
                       "totalOnCall" = :n, "totalAmountCents" = :amount, "submittedAt" = :at, "rejectionReason" = NULL,
                       "signatureKey" = :sig, "updatedAt" = now()
                 WHERE id = :id AND version = :v AND status IN ('DRAFT', 'REJECTED')
                """).param("c", a.contractId()).param("d", rates.dailyRateCents()).param("ot", rates.overtimeHourlyRateCents())
                .param("oc", rates.onCallRateCents()).param("w", totals.workHalfDays()).param("a", totals.absenceHalfDays())
                .param("o", totals.overtimeHours()).param("n", totals.onCall()).param("amount", totals.amountCents())
                .param("at", Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MILLIS))).param("sig", signature.get())
                .param("id", ts.id()).param("v", ts.version()).update();
        if (updated == 0) throw new ApiException.VersionMismatch();
        String code = sealer.seal(ts.id(), false).orElseThrow();
        events.publishEvent(new TimesheetEvents.TimesheetSubmitted(user.id(), ts.id(), ctx.freelancerId(), a.poId(), month,
                totals.workHalfDays(), totals.absenceHalfDays(), totals.overtimeHours(), totals.onCall(), totals.amountCents(),
                rates.dailyRateCents(), rates.overtimeHourlyRateCents(), rates.onCallRateCents(), ts.status()));
        ManagerNotice notice = jdbc.sql("""
                SELECT u.email, u.name, m.name AS mission, u.active FROM "PurchaseOrder" po
                  JOIN "Mission" m ON m.id = po."missionId" JOIN "User" u ON u.id = m."managerId"
                 WHERE po.id = :po
                """).param("po", a.poId())
                .query((rs, i) -> rs.getBoolean("active") ? new ManagerNotice(rs.getString("email"), rs.getString("name"), rs.getString("mission")) : null)
                .optional().orElse(null);
        return new Submitted(ts.version() + 1, code, notice);
    }

    // ---------- Décisions ----------

    record DecisionNotice(String to, String name, int year, int month1, String mission, String decidedBy) {}

    record Decided(int version, DecisionNotice notice) {}

    /**
     * SUBMITTED → VALIDATED | REJECTED dans le périmètre du décideur. Mise à jour conditionnée au statut et à la
     * version lus : deux décisions concurrentes ne peuvent pas s'appliquer toutes les deux.
     */
    @Transactional
    Decided decide(String id, int version, boolean validate, String reason) {
        CurrentUser user = CurrentUser.get().require(Role.MANAGER, Role.ADMIN);
        record Ts(String status, int version, LocalDate month, String email, String name, String mission, String freelancerId) {}
        Ts ts = jdbc.sql("""
                SELECT t.status::text AS status, t.version, t.month, fu.email, fu.name, m.name AS mission, t."freelancerId"
                  FROM "Timesheet" t JOIN "Freelancer" f ON f.id = t."freelancerId" JOIN "User" fu ON fu.id = f."userId"
                  JOIN "PurchaseOrder" po ON po.id = t."purchaseOrderId" JOIN "Mission" m ON m.id = po."missionId"
                 WHERE t.id = :id AND
                """ + TimesheetQueries.timesheetScope(user)).param("id", id).param("scopeUser", user.id())
                .query((rs, i) -> new Ts(rs.getString("status"), rs.getInt("version"), rs.getObject("month", LocalDate.class),
                        rs.getString("email"), rs.getString("name"), rs.getString("mission"), rs.getString("freelancerId")))
                .optional().orElseThrow(ApiException.NotFound::new);
        if (!"SUBMITTED".equals(ts.status()) || ts.version() != version) throw new ApiException.VersionMismatch();
        int updated = validate
                ? jdbc.sql("""
                        UPDATE "Timesheet" SET status = 'VALIDATED', version = version + 1, "validatedAt" = :at,
                               "validatedById" = :by, "rejectionReason" = NULL, "updatedAt" = now()
                         WHERE id = :id AND status = 'SUBMITTED' AND version = :v
                        """).param("at", Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MILLIS))).param("by", user.id())
                        .param("id", id).param("v", version).update()
                : jdbc.sql("""
                        UPDATE "Timesheet" SET status = 'REJECTED', version = version + 1, "rejectionReason" = :reason,
                               "validatedAt" = NULL, "validatedById" = NULL, "authCode" = NULL, "contentHash" = NULL,
                               "submittedCode" = NULL, snapshot = NULL, "updatedAt" = now()
                         WHERE id = :id AND status = 'SUBMITTED' AND version = :v
                        """).param("reason", reason).param("id", id).param("v", version).update();
        if (updated == 0) throw new ApiException.VersionMismatch();
        if (validate) {
            sealer.seal(id, false);
            events.publishEvent(new TimesheetEvents.TimesheetValidated(user.id(), id, ts.freelancerId()));
        } else {
            events.publishEvent(new TimesheetEvents.TimesheetRejected(user.id(), id, ts.freelancerId(), reason));
        }
        YearMonth m = YearMonth.from(ts.month());
        return new Decided(version + 1, new DecisionNotice(ts.email(), ts.name(), m.getYear(), m.getMonthValue(),
                ts.mission(), user.name()));
    }

    static String checkReason(String reason) {
        String r = reason == null ? "" : reason.trim();
        if (r.length() < Rules.MIN_REJECTION_REASON || r.length() > Rules.MAX_REJECTION_REASON)
            throw new ApiException.Validation("Motif obligatoire (" + Rules.MIN_REJECTION_REASON + " à "
                    + Rules.MAX_REJECTION_REASON + " caractères).");
        return r;
    }

    record Bulk(int validated, int skipped, int remaining, List<DecisionNotice> notices) {}

    /**
     * « Tout valider » : relit la file du périmètre et ne valide que les CRA sans avertissement, chacun dans sa
     * transaction avec contrôle de version ; les autres restent pour un examen individuel.
     */
    Bulk validateAllClean() {
        CurrentUser user = CurrentUser.get().require(Role.MANAGER, Role.ADMIN);
        List<String> queue = jdbc.sql("""
                SELECT t.id FROM "Timesheet" t JOIN "PurchaseOrder" po ON po.id = t."purchaseOrderId"
                  JOIN "Mission" m ON m.id = po."missionId"
                 WHERE t.status = 'SUBMITTED' AND
                """ + TimesheetQueries.timesheetScope(user) + " ORDER BY t.\"submittedAt\" ASC LIMIT " + BULK_LIMIT)
                .param("scopeUser", user.id()).query(String.class).list();
        int validated = 0, skipped = 0;
        List<DecisionNotice> notices = new ArrayList<>();
        for (String id : queue) {
            Optional<TimesheetQueries.Review> detail = queries.review(user, id);
            if (detail.isEmpty() || !"SUBMITTED".equals(detail.get().status()) || !Rules.isClean(detail.get().points())) {
                skipped++;
                continue;
            }
            try {
                Decided d = tx.execute(s -> decide(id, detail.get().version(), true, null));
                validated++;
                notices.add(d.notice());
            } catch (ApiException e) {
                skipped++;
            }
        }
        int total = jdbc.sql("""
                SELECT count(*) FROM "Timesheet" t JOIN "PurchaseOrder" po ON po.id = t."purchaseOrderId"
                  JOIN "Mission" m ON m.id = po."missionId" WHERE t.status = 'SUBMITTED' AND
                """ + TimesheetQueries.timesheetScope(user)).param("scopeUser", user.id()).query(Integer.class).single();
        return new Bulk(validated, skipped, Math.max(0, total - skipped), notices);
    }

}
