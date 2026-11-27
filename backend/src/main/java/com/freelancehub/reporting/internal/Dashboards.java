package com.freelancehub.reporting.internal;

import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.referential.Health;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Role;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tableau de bord du pilotage (portage de {@code dashboard()} et {@code expectedTimesheets()} de
 * {@code src/lib/queries/referential.ts}) : période de clôture en cours, retards de la période précédente, KPI,
 * consommation des BC actifs et alertes, dans le périmètre de l'utilisateur (missions du manager ; tout pour Admin et
 * Finance). Lectures dans les vues {@code reporting_*} seulement ; requêtes calquées sur celles de Prisma (mêmes
 * jointures, mêmes tris) pour que les listes de noms des alertes sortent dans le même ordre.
 */
@Service
@Transactional(readOnly = true)
class Dashboards {

    record Dashboard(Period period, Late late, Kpis kpis, Closing closing, List<MissionLine> missions,
                     List<Alerts.Alert> alerts) {}

    record Period(int year, int month1, LocalDate deadline, String label) {}

    record Late(String label, LocalDate deadline, int count) {}

    record Kpis(int activeFreelancers, int activeMissions, int billedHalfDays, int budgetHalfDays, int consumedHalfDays,
                int late, int missing) {}

    record Closing(int expected, int validated, int toValidate, int missing) {}

    /** {@code level} : "ok" | "tight" | "exceeded". */
    record MissionLine(String id, String mission, String po, int budgetHalfDays, int consumedHalfDays, String level) {}

    private static final String[] MONTHS = {"janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août",
            "septembre", "octobre", "novembre", "décembre"};

    private final JdbcClient jdbc;

    Dashboards(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Périmètre des missions (alias {@code m} de reporting_missions) : fragment fixe choisi selon le rôle. */
    private static String missionScope(CurrentUser user) {
        if (user.role() == Role.MANAGER) return "m.manager_id = :scopeUser";
        if (user.is(Role.ADMIN, Role.FINANCE)) return "TRUE";
        return "FALSE";
    }

    private JdbcClient.StatementSpec sql(String sql, CurrentUser user) {
        JdbcClient.StatementSpec spec = jdbc.sql(sql);
        return sql.contains(":scopeUser") ? spec.param("scopeUser", user.id()) : spec;
    }

    /** « Novembre 2026 » ({@code formatMonth} en fr-FR, initiale en majuscule). */
    static String label(YearMonth month) {
        String name = MONTHS[month.getMonthValue() - 1];
        return Character.toUpperCase(name.charAt(0)) + name.substring(1) + " " + month.getYear();
    }

    Dashboard dashboard(CurrentUser user, LocalDate today) {
        YearMonth period = BusinessCalendar.closingPeriod(today);
        // Période précédente : son échéance (le 5 de ce mois) peut être passée avec des CRA manquants.
        YearMonth previous = BusinessCalendar.closingPeriod(today.withDayOfMonth(1));
        List<ActivePo> activePos = activePurchaseOrders(user, today);
        List<ActiveContract> activeContracts = activeContracts(user, today);
        Expected closing = expected(user, period);
        Expected previousClosing = previous.equals(period) ? null : expected(user, previous);
        List<Alerts.Documents> documents = documents(user, today);

        // Retard : CRA de la période précédente toujours non déposés après son échéance.
        LocalDate previousDeadline = BusinessCalendar.closingDeadline(previous);
        List<ExpectedTimesheet> late = previousClosing != null && today.isAfter(previousDeadline)
                ? previousClosing.missing() : List.of();
        String lateLabel = label(previous);

        int budget = activePos.stream().mapToInt(ActivePo::budgetHalfDays).sum();
        int consumed = activePos.stream().mapToInt(ActivePo::consumedHalfDays).sum();
        List<Alerts.Alert> alerts = Alerts.build(today,
                activePos.stream().map(p -> new Alerts.PurchaseOrder(p.number(), p.mission(), p.budgetHalfDays(),
                        p.consumedHalfDays())).toList(),
                activeContracts.stream().map(c -> new Alerts.Contract(c.freelancer(), c.freelancerId(), c.mission(),
                        c.endDate())).toList(),
                documents,
                late.stream().map(e -> new Alerts.Late(e.freelancer(), e.freelancerId(), e.mission())).toList(),
                lateLabel);

        Set<String> freelancers = new HashSet<>();
        Set<String> missions = new HashSet<>();
        activeContracts.forEach(c -> {
            freelancers.add(c.freelancerId());
            missions.add(c.missionId());
        });
        return new Dashboard(
                new Period(period.getYear(), period.getMonthValue(), BusinessCalendar.closingDeadline(period), label(period)),
                new Late(lateLabel, previousDeadline, late.size()),
                new Kpis(freelancers.size(), missions.size(), closing.billedHalfDays(), budget, consumed, late.size(),
                        closing.missing().size()),
                new Closing(closing.expected(), closing.validated(), closing.toValidate(), closing.missing().size()),
                activePos.stream().map(p -> new MissionLine(p.id(), p.mission(), p.number(), p.budgetHalfDays(),
                        p.consumedHalfDays(), Health.poLevel(p.budgetHalfDays(), p.consumedHalfDays()))).toList(),
                alerts);
    }

    // ---------- Bons de commande actifs (listMissions, puis BC non terminés) ----------

    private record ActivePo(String id, String number, int budgetHalfDays, int consumedHalfDays, String mission) {}

    private List<ActivePo> activePurchaseOrders(CurrentUser user, LocalDate today) {
        record M(String id, String name) {}
        List<M> missions = sql("SELECT m.id, m.name FROM reporting_missions m WHERE " + missionScope(user)
                + " ORDER BY m.end_date DESC, m.name ASC", user)
                .query((rs, i) -> new M(rs.getString(1), rs.getString(2))).list();
        if (missions.isEmpty()) return List.of();
        record P(String id, String number, int budget, LocalDate end, String missionId) {}
        Map<String, List<P>> byMission = new HashMap<>();
        jdbc.sql("""
                SELECT id, number, budget_half_days, end_date, mission_id FROM reporting_purchase_orders
                 WHERE mission_id IN (:ids) ORDER BY start_date ASC
                """).param("ids", missions.stream().map(M::id).toList())
                .query((rs, i) -> new P(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getObject(4, LocalDate.class),
                        rs.getString(5))).list()
                .forEach(p -> byMission.computeIfAbsent(p.missionId(), k -> new ArrayList<>()).add(p));
        Map<String, Integer> consumption = new HashMap<>();
        List<String> poIds = byMission.values().stream().flatMap(List::stream).map(P::id).toList();
        if (!poIds.isEmpty()) {
            jdbc.sql("SELECT purchase_order_id, consumed_half_days FROM reporting_po_consumption WHERE purchase_order_id IN (:ids)")
                    .param("ids", poIds).query((rs, i) -> Map.entry(rs.getString(1), rs.getInt(2))).list()
                    .forEach(e -> consumption.put(e.getKey(), e.getValue()));
        }
        List<ActivePo> active = new ArrayList<>();
        for (M m : missions) {
            for (P p : byMission.getOrDefault(m.id(), List.of())) {
                if (!p.end().isBefore(today))
                    active.add(new ActivePo(p.id(), p.number(), p.budget(), consumption.getOrDefault(p.id(), 0), m.name()));
            }
        }
        return active;
    }

    // ---------- Contrats en cours ----------

    private record ActiveContract(String freelancerId, String freelancer, String missionId, String mission,
                                  LocalDate endDate) {}

    private List<ActiveContract> activeContracts(CurrentUser user, LocalDate today) {
        record C(String freelancerId, String missionId, LocalDate end) {}
        List<C> rows = sql("""
                SELECT c.end_date, c.freelancer_id, c.mission_id FROM reporting_contracts c
                  LEFT JOIN reporting_missions m ON m.id = c.mission_id
                  LEFT JOIN reporting_freelancers f ON f.id = c.freelancer_id
                 WHERE %s AND c.start_date <= :today AND c.end_date >= :today AND f.active = true
                """.formatted(missionScope(user)), user).param("today", today)
                .query((rs, i) -> new C(rs.getString(2), rs.getString(3), rs.getObject(1, LocalDate.class))).list();
        Map<String, String> names = freelancerNames(rows.stream().map(C::freelancerId).distinct().toList());
        Map<String, String> missions = missionNames(rows.stream().map(C::missionId).distinct().toList());
        return rows.stream().map(c -> new ActiveContract(c.freelancerId(), names.get(c.freelancerId()), c.missionId(),
                missions.get(c.missionId()), c.end())).toList();
    }

    private Map<String, String> freelancerNames(List<String> ids) {
        Map<String, String> names = new HashMap<>();
        if (ids.isEmpty()) return names;
        jdbc.sql("SELECT id, name FROM reporting_freelancers WHERE id IN (:ids)").param("ids", ids)
                .query((rs, i) -> Map.entry(rs.getString(1), rs.getString(2))).list()
                .forEach(e -> names.put(e.getKey(), e.getValue()));
        return names;
    }

    private Map<String, String> missionNames(List<String> ids) {
        Map<String, String> names = new HashMap<>();
        if (ids.isEmpty()) return names;
        jdbc.sql("SELECT id, name FROM reporting_missions WHERE id IN (:ids)").param("ids", ids)
                .query((rs, i) -> Map.entry(rs.getString(1), rs.getString(2))).list()
                .forEach(e -> names.put(e.getKey(), e.getValue()));
        return names;
    }

    // ---------- CRA attendus d'un mois (expectedTimesheets) ----------

    private record ExpectedTimesheet(String freelancer, String freelancerId, String mission, String poId) {}

    private record Expected(int expected, int validated, int toValidate, List<ExpectedTimesheet> missing, int billedHalfDays) {}

    /**
     * Un CRA attendu par (freelance, BC) dont la période mois ∩ contrat ∩ BC n'est pas vide (même règle que l'écran de
     * saisie) ; comptes désactivés exclus.
     */
    private Expected expected(CurrentUser user, YearMonth month) {
        LocalDate first = month.atDay(1), last = month.atEndOfMonth();
        record C(String freelancerId, LocalDate start, LocalDate end, String missionId) {}
        List<C> contracts = sql("""
                SELECT c.freelancer_id, c.start_date, c.end_date, c.mission_id FROM reporting_contracts c
                  LEFT JOIN reporting_missions m ON m.id = c.mission_id
                  LEFT JOIN reporting_freelancers f ON f.id = c.freelancer_id
                 WHERE %s AND c.start_date <= :last AND c.end_date >= :first AND f.active = true
                """.formatted(missionScope(user)), user).param("first", first).param("last", last)
                .query((rs, i) -> new C(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getObject(3, LocalDate.class),
                        rs.getString(4))).list();
        record P(String id, LocalDate start, LocalDate end, String missionId) {}
        Map<String, List<P>> posByMission = new HashMap<>();
        List<String> missionIds = contracts.stream().map(C::missionId).distinct().toList();
        if (!missionIds.isEmpty()) {
            jdbc.sql("""
                    SELECT id, start_date, end_date, mission_id FROM reporting_purchase_orders
                     WHERE start_date <= :last AND end_date >= :first AND mission_id IN (:ids)
                    """).param("first", first).param("last", last).param("ids", missionIds)
                    .query((rs, i) -> new P(rs.getString(1), rs.getObject(2, LocalDate.class), rs.getObject(3, LocalDate.class),
                            rs.getString(4))).list()
                    .forEach(p -> posByMission.computeIfAbsent(p.missionId(), k -> new ArrayList<>()).add(p));
        }
        Map<String, String> names = freelancerNames(contracts.stream().map(C::freelancerId).distinct().toList());
        Map<String, String> missions = missionNames(missionIds);

        record T(String freelancerId, String poId, String status, int work) {}
        List<T> timesheets = sql("""
                SELECT t.freelancer_id, t.purchase_order_id, t.status, t.total_work_half_days FROM reporting_timesheets t
                  LEFT JOIN reporting_purchase_orders po ON po.id = t.purchase_order_id
                  LEFT JOIN reporting_missions m ON m.id = po.mission_id
                 WHERE t.month = :first AND %s
                """.formatted(missionScope(user)), user).param("first", first)
                .query((rs, i) -> new T(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4))).list();

        // Ordre d'insertion conservé, valeur remplacée par le dernier contrat (Map.set de JavaScript).
        Map<String, ExpectedTimesheet> expected = new LinkedHashMap<>();
        for (C c : contracts) {
            for (P po : posByMission.getOrDefault(c.missionId(), List.of())) {
                LocalDate start = max(max(c.start(), po.start()), first);
                LocalDate end = min(min(c.end(), po.end()), last);
                if (start.isAfter(end)) continue;
                expected.put(c.freelancerId() + ":" + po.id(), new ExpectedTimesheet(names.get(c.freelancerId()),
                        c.freelancerId(), missions.get(c.missionId()), po.id()));
            }
        }
        Map<String, String> statusOf = new HashMap<>();
        timesheets.forEach(t -> statusOf.put(t.freelancerId() + ":" + t.poId(), t.status()));
        int validated = 0, toValidate = 0;
        List<ExpectedTimesheet> missing = new ArrayList<>();
        for (Map.Entry<String, ExpectedTimesheet> e : expected.entrySet()) {
            String s = statusOf.get(e.getKey());
            if ("VALIDATED".equals(s)) validated++;
            else if ("SUBMITTED".equals(s)) toValidate++;
            else missing.add(e.getValue());
        }
        int billed = timesheets.stream().filter(t -> t.status().equals("SUBMITTED") || t.status().equals("VALIDATED"))
                .mapToInt(T::work).sum();
        return new Expected(expected.size(), validated, toValidate, missing, billed);
    }

    // ---------- Pièces des freelances en mission ----------

    private List<Alerts.Documents> documents(CurrentUser user, LocalDate today) {
        record F(String id, String name) {}
        List<F> freelancers = sql("""
                SELECT f.id, f.name FROM reporting_freelancers f
                 WHERE EXISTS (SELECT 1 FROM reporting_contracts c LEFT JOIN reporting_missions m ON m.id = c.mission_id
                                WHERE %s AND c.end_date >= :today AND c.freelancer_id = f.id)
                   AND f.active = true
                """.formatted(missionScope(user)), user).param("today", today)
                .query((rs, i) -> new F(rs.getString(1), rs.getString(2))).list();
        if (freelancers.isEmpty()) return List.of();
        Map<String, List<Health.DocumentInput>> docs = new HashMap<>();
        jdbc.sql("SELECT freelancer_id, kind, expires_at FROM reporting_freelancer_documents WHERE freelancer_id IN (:ids)")
                .param("ids", freelancers.stream().map(F::id).toList())
                .query((rs, i) -> Map.entry(rs.getString(1), new Health.DocumentInput(rs.getString(2),
                        rs.getObject(3, LocalDate.class)))).list()
                .forEach(e -> docs.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        return freelancers.stream().map(f -> new Alerts.Documents(f.name(), f.id(),
                Health.documentStates(docs.getOrDefault(f.id(), List.of()), today))).toList();
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }
}
