package com.freelancehub.absence.internal;

import com.freelancehub.absence.AbsenceEvents;
import com.freelancehub.absence.AbsenceEvents.Recipient;
import com.freelancehub.absence.Absences;
import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.calendar.Holidays;
import com.freelancehub.referential.ContractPeriod;
import com.freelancehub.referential.Referential;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.Checks;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Ids;
import com.freelancehub.shared.Role;
import java.text.Collator;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Absences (portage de {@code absences/actions.ts}, {@code queries/absences.ts}). */
@Service
class AbsenceService implements Absences {

    /** Durée maximale d'une déclaration (au-delà : fin de mission, à traiter par l'admin). */
    static final int MAX_ABSENCE_DAYS = 120;
    static final int MAX_RETROACTIVE_DAYS = 31;
    static final List<String> KINDS = List.of("LEAVE", "UNAVAILABLE", "SICK");

    private final JdbcClient jdbc;
    private final Referential referential;
    private final Holidays holidays;
    private final ApplicationEventPublisher events;

    AbsenceService(JdbcClient jdbc, Referential referential, Holidays holidays, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.referential = referential;
        this.holidays = holidays;
        this.events = events;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Range> declaredInMonth(String freelancerId, YearMonth month) {
        return jdbc.sql("""
                SELECT "startDate", "endDate" FROM "Absence"
                 WHERE "freelancerId" = :id AND "startDate" <= :last AND "endDate" >= :first
                """).param("id", freelancerId).param("first", month.atDay(1)).param("last", month.atEndOfMonth())
                .query((rs, i) -> new Range(rs.getObject(1, LocalDate.class), rs.getObject(2, LocalDate.class))).list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<PersonalData> personalData(String freelancerId) {
        CurrentUser.get().requirePersonalDataOf(freelancerId, null);
        return jdbc.sql("""
                SELECT id, kind::text AS kind, "startDate", "endDate", comment, "createdAt" FROM "Absence"
                 WHERE "freelancerId" = :id
                """).param("id", freelancerId)
                .query((rs, i) -> new PersonalData(rs.getString("id"), rs.getString("kind"),
                        rs.getObject("startDate", LocalDate.class), rs.getObject("endDate", LocalDate.class),
                        rs.getString("comment"), rs.getTimestamp("createdAt").toInstant())).list();
    }

    record DeclareInput(String kind, String start, String end, String comment) {}

    record Outcome(String id, String freelancerName, String kind, LocalDate start, LocalDate end, List<Recipient> managers) {}

    /**
     * Déclaration par le freelance. Rétroactivité limitée à 31 jours ; pas de chevauchement avec une absence déjà
     * déclarée (déclarations d'un même freelance sérialisées par un verrou consultatif).
     */
    @Transactional
    Outcome declare(DeclareInput in) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE);
        Checks c = new Checks();
        c.require(KINDS.contains(in.kind()), "kind", "Type d'absence invalide");
        LocalDate start = c.date(in.start(), "start");
        LocalDate end = c.date(in.end(), "end");
        String comment = Checks.optional(in.comment());
        c.require(comment == null || comment.length() <= 300, "comment", "300 caractères maximum");
        if (start != null && end != null) {
            c.require(!end.isBefore(start), "end", "La fin précède le début");
            c.require(end.isBefore(start) || BusinessCalendar.daysBetween(start, end) < MAX_ABSENCE_DAYS, "end",
                    MAX_ABSENCE_DAYS + " jours maximum");
        }
        c.throwIfAny();
        if (BusinessCalendar.daysBetween(start, BusinessCalendar.today()) > MAX_RETROACTIVE_DAYS) {
            throw Checks.fieldProblem("Déclaration rétroactive limitée à 31 jours.", "start", "Trop ancienne");
        }
        if (user.freelancerId() == null) throw new ApiException.Validation("Fiche freelance introuvable.");
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:key))").param("key", "absence:" + user.freelancerId()).query().singleRow();
        int overlap = jdbc.sql("""
                SELECT count(*) FROM "Absence" WHERE "freelancerId" = :f AND "startDate" <= :end AND "endDate" >= :start
                """).param("f", user.freelancerId()).param("start", start).param("end", end).query(Integer.class).single();
        if (overlap > 0) {
            throw Checks.fieldProblem("Une absence est déjà déclarée sur tout ou partie de ces dates.", "start", "Chevauchement");
        }
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "Absence" (id, "freelancerId", kind, "startDate", "endDate", comment)
                VALUES (:id, :f, :kind::"AbsenceKind", :start, :end, :comment)
                """).param("id", id).param("f", user.freelancerId()).param("kind", in.kind()).param("start", start)
                .param("end", end).param("comment", comment).update();
        List<Recipient> managers = recipients(user.freelancerId(), start, end);
        events.publishEvent(new AbsenceEvents.AbsenceDeclared(user.id(), id, user.freelancerId(), user.name(), in.kind(),
                start, end, managers));
        return new Outcome(id, user.name(), in.kind(), start, end, managers);
    }

    private List<Recipient> recipients(String freelancerId, LocalDate start, LocalDate end) {
        return referential.managersOf(freelancerId, start, end).stream().map(m -> new Recipient(m.name(), m.email())).toList();
    }

    /** Annulation : par le freelance pour une absence qui n'a pas commencé, ou par l'admin. */
    @Transactional
    Outcome cancel(String id) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE, Role.ADMIN);
        record A(String id, String kind, LocalDate start, LocalDate end, String freelancerId, String userId) {}
        Optional<A> found = jdbc.sql("""
                SELECT a.id, a.kind::text, a."startDate", a."endDate", a."freelancerId", f."userId"
                  FROM "Absence" a JOIN "Freelancer" f ON f.id = a."freelancerId" WHERE a.id = :id
                """).param("id", id == null ? "" : id)
                .query((rs, i) -> new A(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class),
                        rs.getObject(4, LocalDate.class), rs.getString(5), rs.getString(6))).optional();
        A a = found.filter(x -> user.role() != Role.FREELANCE || user.id().equals(x.userId()))
                .orElseThrow(() -> new ApiException.Validation("Absence introuvable."));
        if (user.role() == Role.FREELANCE && !a.start().isAfter(BusinessCalendar.today())) {
            throw new ApiException.Validation("Une absence commencée ne peut plus être annulée : contactez l'administrateur.");
        }
        jdbc.sql("DELETE FROM \"Absence\" WHERE id = :id").param("id", a.id()).update();
        String name = referential.freelancerName(a.freelancerId());
        List<Recipient> managers = recipients(a.freelancerId(), a.start(), a.end());
        events.publishEvent(new AbsenceEvents.AbsenceCancelled(user.id(), a.id(), a.freelancerId(), name, a.kind(),
                a.start(), a.end(), managers));
        return new Outcome(a.id(), name, a.kind(), a.start(), a.end(), managers);
    }

    record AbsenceRow(String id, String kind, LocalDate start, LocalDate end, String comment) {}

    /** Absences du freelance connecté (les plus récentes d'abord, 100 au plus). */
    @Transactional(readOnly = true)
    List<AbsenceRow> mine() {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE);
        if (user.freelancerId() == null) return List.of();
        return jdbc.sql("""
                SELECT id, kind::text, "startDate", "endDate", comment FROM "Absence"
                 WHERE "freelancerId" = :f ORDER BY "startDate" DESC LIMIT 100
                """).param("f", user.freelancerId())
                .query((rs, i) -> new AbsenceRow(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class),
                        rs.getObject(4, LocalDate.class), rs.getString(5))).list();
    }

    record BoardRow(String id, String name, String missions, List<AbsenceRow> absences) {}

    record Board(List<BoardRow> rows, List<Capacity.MissionCapacity> capacity) {}

    /**
     * Plan de charge du mois : freelance → lui-même ; manager → les freelances de ses missions ; admin → tous. Un
     * manager ne voit que la partie d'une absence qui tombe pendant le rattachement à l'une de ses missions, et
     * jamais les commentaires.
     */
    @Transactional(readOnly = true)
    Board board(YearMonth month) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE, Role.MANAGER, Role.ADMIN);
        LocalDate first = month.atDay(1);
        LocalDate last = month.atEndOfMonth();
        List<ContractPeriod> contracts = referential.contractsInMonth(user, month);
        Map<String, List<AbsenceRow>> absencesOf = new HashMap<>();
        List<String> freelancerIds = contracts.stream().map(ContractPeriod::freelancerId).distinct().toList();
        if (!freelancerIds.isEmpty()) {
            jdbc.sql("""
                    SELECT id, kind::text, "startDate", "endDate", "freelancerId" FROM "Absence"
                     WHERE "freelancerId" IN (:ids) AND "startDate" <= :last AND "endDate" >= :first
                     ORDER BY "startDate" ASC
                    """).param("ids", freelancerIds).param("first", first).param("last", last)
                    .query((rs, i) -> Map.entry(rs.getString(5), new AbsenceRow(rs.getString(1), rs.getString(2),
                            rs.getObject(3, LocalDate.class), rs.getObject(4, LocalDate.class), null)))
                    .list().forEach(e -> absencesOf.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        }
        record Person(String id, String name, Set<String> missions, Map<String, AbsenceRow> absences) {}
        record Mission(String id, String name, String country, Map<String, Capacity.Member> members) {}
        Map<String, Person> people = new LinkedHashMap<>();
        Map<String, Mission> missions = new LinkedHashMap<>();
        Capacity.Range monthRange = new Capacity.Range(first, last);
        for (ContractPeriod c : contracts) {
            Capacity.Range period = clip(new Capacity.Range(c.start(), c.end()), monthRange);
            List<AbsenceRow> absences = absencesOf.getOrDefault(c.freelancerId(), List.of());
            Person person = people.computeIfAbsent(c.freelancerId(),
                    k -> new Person(k, c.freelancerName(), new LinkedHashSet<>(), new LinkedHashMap<>()));
            person.missions().add(c.missionName());
            for (AbsenceRow a : absences) {
                AbsenceRow visible = a;
                if (user.role() != Role.FREELANCE) {
                    Capacity.Range clipped = clip(new Capacity.Range(a.start(), a.end()), period);
                    visible = clipped == null ? null : new AbsenceRow(a.id(), a.kind(), clipped.start(), clipped.end(), null);
                }
                if (visible != null) person.absences().put(a.id() + ":" + visible.start(), visible);
            }
            Mission mission = missions.computeIfAbsent(c.missionId(),
                    k -> new Mission(k, c.missionName(), c.country(), new LinkedHashMap<>()));
            Capacity.Member member = mission.members().computeIfAbsent(c.freelancerId(), k -> new Capacity.Member(k,
                    c.freelancerName(), new ArrayList<>(),
                    absences.stream().map(a -> new Capacity.Range(a.start(), a.end())).toList()));
            member.periods().add(period);
        }
        List<Capacity.MissionCapacity> capacity = new ArrayList<>(missions.values().stream()
                .map(m -> Capacity.of(m.id(), m.name(), month, holidays.datesForMonth(m.country(), month),
                        List.copyOf(m.members().values())))
                .toList());
        capacity.sort(Comparator.comparingDouble(Capacity.MissionCapacity::ratio).reversed());
        Collator fr = Collator.getInstance(Locale.FRENCH);
        List<BoardRow> rows = new ArrayList<>(people.values().stream()
                .map(p -> new BoardRow(p.id(), p.name(), String.join(", ", p.missions()),
                        p.absences().values().stream().sorted(Comparator.comparing(AbsenceRow::start)).toList()))
                .toList());
        rows.sort(Comparator.comparing(BoardRow::name, fr));
        return new Board(rows, capacity);
    }

    private static Capacity.Range clip(Capacity.Range r, Capacity.Range p) {
        LocalDate start = r.start().isAfter(p.start()) ? r.start() : p.start();
        LocalDate end = r.end().isBefore(p.end()) ? r.end() : p.end();
        return start.isAfter(end) ? null : new Capacity.Range(start, end);
    }
}
