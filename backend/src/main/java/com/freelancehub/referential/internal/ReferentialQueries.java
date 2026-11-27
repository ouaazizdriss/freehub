package com.freelancehub.referential.internal;

import com.freelancehub.referential.Assignment;
import com.freelancehub.referential.Assignment.Period;
import com.freelancehub.referential.Assignment.Rates;
import com.freelancehub.referential.ContractPeriod;
import com.freelancehub.referential.Health;
import com.freelancehub.referential.Referential;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Role;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lectures du référentiel (portage de {@code src/lib/queries/referential.ts} et d'{@code assignmentsForMonth}). */
@Service
@Transactional(readOnly = true)
class ReferentialQueries implements Referential {

    private final JdbcClient jdbc;

    ReferentialQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private JdbcClient.StatementSpec sql(String sql, CurrentUser user) {
        JdbcClient.StatementSpec spec = jdbc.sql(sql);
        if (sql.contains(":scopeUser")) spec = spec.param("scopeUser", user.id());
        if (sql.contains(":scopeSince")) spec = spec.param("scopeSince", Scope.since());
        return spec;
    }

    // ---------- Portefeuille ----------

    record FreelancerRow(String id, String name, String email, String jobTitle, boolean active, String missionName,
                         String poNumber, Integer dailyRateCents, String currency, Integer poBudgetHalfDays,
                         Integer poConsumedHalfDays, LocalDate contractEnd, Map<String, String> documents, String status) {}

    private record ContractRef(String id, String freelancerId, LocalDate start, LocalDate end, int dailyRateCents,
                               String currency, String missionId, String missionName) {}

    private record PoRef(String id, String missionId, String number, int budgetHalfDays, LocalDate start, LocalDate end,
                         String currency) {}

    List<FreelancerRow> listFreelancers(CurrentUser user, LocalDate today) {
        record F(String id, String jobTitle, String name, String email, boolean active) {}
        List<F> freelancers = sql("""
                SELECT f.id, f."jobTitle", u.name, u.email, u.active
                  FROM "Freelancer" f JOIN "User" u ON u.id = f."userId"
                 WHERE %s ORDER BY u.name
                """.formatted(Scope.freelancer(user, "f")), user)
                .query((rs, i) -> new F(rs.getString("id"), rs.getString("jobTitle"), rs.getString("name"),
                        rs.getString("email"), rs.getBoolean("active"))).list();
        if (freelancers.isEmpty()) return List.of();
        List<String> ids = freelancers.stream().map(F::id).toList();

        String contractScope = user.role() == Role.MANAGER ? Scope.mission(user, "m") : "TRUE";
        List<ContractRef> contracts = sql("""
                SELECT c.id, c."freelancerId", c."startDate", c."endDate", c."dailyRateCents", c.currency,
                       m.id AS "missionId", m.name AS "missionName"
                  FROM "Contract" c JOIN "Mission" m ON m.id = c."missionId"
                 WHERE c."freelancerId" IN (:ids) AND %s
                 ORDER BY c."endDate" DESC
                """.formatted(contractScope), user).param("ids", ids)
                .query(ReferentialQueries::contractRef).list();
        Map<String, List<PoRef>> posByMission = posByMission(contracts.stream().map(ContractRef::missionId).distinct().toList());
        Map<String, List<Health.DocumentInput>> docs = documentInputs(ids);

        Map<String, ContractRef> picked = new HashMap<>();
        Map<String, PoRef> pickedPo = new HashMap<>();
        for (F f : freelancers) {
            List<ContractRef> own = contracts.stream().filter(c -> c.freelancerId().equals(f.id())).toList();
            ContractRef c = own.stream().filter(x -> !x.start().isAfter(today) && !x.end().isBefore(today)).findFirst()
                    .orElse(own.isEmpty() ? null : own.get(0));
            if (c == null) continue;
            picked.put(f.id(), c);
            List<PoRef> pos = posByMission.getOrDefault(c.missionId(), List.of());
            PoRef po = pos.stream().filter(p -> !p.start().isAfter(today) && !p.end().isBefore(today)).findFirst()
                    .orElse(pos.isEmpty() ? null : pos.get(0));
            if (po != null) pickedPo.put(f.id(), po);
        }
        Map<String, Integer> consumed = consumption(pickedPo.values().stream().map(PoRef::id).toList());

        List<FreelancerRow> rows = new ArrayList<>();
        for (F f : freelancers) {
            ContractRef c = picked.get(f.id());
            PoRef po = pickedPo.get(f.id());
            Integer used = po == null ? null : consumed.getOrDefault(po.id(), 0);
            Map<String, String> states = Health.documentStates(docs.getOrDefault(f.id(), List.of()), today);
            LocalDate end = c == null ? null : c.end();
            String status = f.active()
                    ? Health.freelancerStatus(end, po == null ? null : Health.poLevel(po.budgetHalfDays(), used), states, today)
                    : "INACTIVE";
            rows.add(new FreelancerRow(f.id(), f.name(), f.email(), f.jobTitle(), f.active(),
                    c == null ? null : c.missionName(), po == null ? null : po.number(),
                    c == null ? null : c.dailyRateCents(), c == null ? "EUR" : c.currency(),
                    po == null ? null : po.budgetHalfDays(), used, end, states, status));
        }
        return rows;
    }

    private static ContractRef contractRef(ResultSet rs, int i) throws SQLException {
        return new ContractRef(rs.getString("id"), rs.getString("freelancerId"), rs.getObject("startDate", LocalDate.class),
                rs.getObject("endDate", LocalDate.class), rs.getInt("dailyRateCents"), rs.getString("currency"),
                rs.getString("missionId"), rs.getString("missionName"));
    }

    /** BC par mission, du plus récent (fin) au plus ancien. */
    private Map<String, List<PoRef>> posByMission(List<String> missionIds) {
        Map<String, List<PoRef>> result = new HashMap<>();
        if (missionIds.isEmpty()) return result;
        jdbc.sql("""
                SELECT id, "missionId", number, "budgetHalfDays", "startDate", "endDate", currency
                  FROM "PurchaseOrder" WHERE "missionId" IN (:ids) ORDER BY "endDate" DESC
                """).param("ids", missionIds)
                .query((rs, i) -> new PoRef(rs.getString("id"), rs.getString("missionId"), rs.getString("number"),
                        rs.getInt("budgetHalfDays"), rs.getObject("startDate", LocalDate.class),
                        rs.getObject("endDate", LocalDate.class), rs.getString("currency")))
                .list().forEach(p -> result.computeIfAbsent(p.missionId(), k -> new ArrayList<>()).add(p));
        return result;
    }

    Map<String, Integer> consumption(List<String> poIds) {
        Map<String, Integer> result = new HashMap<>();
        if (poIds.isEmpty()) return result;
        jdbc.sql("SELECT purchase_order_id, consumed_half_days FROM reporting_po_consumption WHERE purchase_order_id IN (:ids)")
                .param("ids", poIds)
                .query((rs, i) -> Map.entry(rs.getString(1), rs.getInt(2))).list()
                .forEach(e -> result.put(e.getKey(), e.getValue()));
        return result;
    }

    private Map<String, List<Health.DocumentInput>> documentInputs(List<String> freelancerIds) {
        Map<String, List<Health.DocumentInput>> result = new HashMap<>();
        jdbc.sql("SELECT freelancer_id, kind, expires_at FROM reporting_freelancer_documents WHERE freelancer_id IN (:ids)")
                .param("ids", freelancerIds)
                .query((rs, i) -> Map.entry(rs.getString(1),
                        new Health.DocumentInput(rs.getString(2), rs.getObject(3, LocalDate.class))))
                .list().forEach(e -> result.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        return result;
    }

    // ---------- Missions ----------

    record MissionView(String id, String name, String country, LocalDate startDate, LocalDate endDate, Named manager,
                       List<PoView> purchaseOrders, Map<String, Integer> _count) {}

    record PoView(String id, String number, int budgetHalfDays, String currency, LocalDate startDate, LocalDate endDate,
                  int consumedHalfDays) {}

    record Named(String id, String name) {}

    List<MissionView> listMissions(CurrentUser user) {
        record M(String id, String name, String country, LocalDate start, LocalDate end, String managerId,
                 String managerName, int contracts) {}
        List<M> missions = sql("""
                SELECT m.id, m.name, m.country, m."startDate", m."endDate", u.id AS "managerId", u.name AS "managerName",
                       (SELECT count(*) FROM "Contract" c WHERE c."missionId" = m.id)::int AS contracts
                  FROM "Mission" m JOIN "User" u ON u.id = m."managerId"
                 WHERE %s ORDER BY m."endDate" DESC, m.name ASC
                """.formatted(Scope.mission(user, "m")), user)
                .query((rs, i) -> new M(rs.getString("id"), rs.getString("name"), rs.getString("country"),
                        rs.getObject("startDate", LocalDate.class), rs.getObject("endDate", LocalDate.class),
                        rs.getString("managerId"), rs.getString("managerName"), rs.getInt("contracts"))).list();
        Map<String, List<PoRef>> pos = new HashMap<>();
        if (!missions.isEmpty()) {
            jdbc.sql("""
                    SELECT id, "missionId", number, "budgetHalfDays", "startDate", "endDate", currency
                      FROM "PurchaseOrder" WHERE "missionId" IN (:ids) ORDER BY "startDate" ASC
                    """).param("ids", missions.stream().map(M::id).toList())
                    .query((rs, i) -> new PoRef(rs.getString("id"), rs.getString("missionId"), rs.getString("number"),
                            rs.getInt("budgetHalfDays"), rs.getObject("startDate", LocalDate.class),
                            rs.getObject("endDate", LocalDate.class), rs.getString("currency")))
                    .list().forEach(p -> pos.computeIfAbsent(p.missionId(), k -> new ArrayList<>()).add(p));
        }
        Map<String, Integer> consumed = consumption(pos.values().stream().flatMap(List::stream).map(PoRef::id).toList());
        return missions.stream().map(m -> new MissionView(m.id(), m.name(), m.country(), m.start(), m.end(),
                new Named(m.managerId(), m.managerName()),
                pos.getOrDefault(m.id(), List.of()).stream().map(p -> new PoView(p.id(), p.number(), p.budgetHalfDays(),
                        p.currency(), p.start(), p.end(), consumed.getOrDefault(p.id(), 0))).toList(),
                Map.of("contracts", m.contracts()))).toList();
    }

    List<Named> listManagers() {
        return jdbc.sql("SELECT id, name FROM \"User\" WHERE role = 'MANAGER' AND active ORDER BY name")
                .query((rs, i) -> new Named(rs.getString(1), rs.getString(2))).list();
    }

    record MissionOption(String id, String name, LocalDate startDate, LocalDate endDate) {}

    List<MissionOption> listMissionOptions() {
        return jdbc.sql("SELECT id, name, \"startDate\", \"endDate\" FROM \"Mission\" ORDER BY name")
                .query((rs, i) -> new MissionOption(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class),
                        rs.getObject(4, LocalDate.class))).list();
    }

    // ---------- Fiche ----------

    record FreelancerDetail(String id, String jobTitle, String company, String siret, UserView user,
                            List<DocumentView> documents, List<ContractView> contracts) {}

    record UserView(String id, String name, String email, boolean active) {}

    record DocumentView(String id, String kind, String fileName, Integer sizeBytes, Instant uploadedAt,
                        LocalDate expiresAt, boolean hasFile) {}

    record ContractView(String id, LocalDate startDate, LocalDate endDate, int dailyRateCents, int overtimeHourlyRateCents,
                        int onCallRateCents, String currency, Named mission, Map<String, Integer> _count,
                        int submittedCount) {}

    Optional<FreelancerDetail> getFreelancer(CurrentUser user, String id) {
        record F(String id, String jobTitle, String company, String siret, UserView user) {}
        Optional<F> found = sql("""
                SELECT f.id, f."jobTitle", f.company, f.siret, u.id AS "userId", u.name, u.email, u.active
                  FROM "Freelancer" f JOIN "User" u ON u.id = f."userId"
                 WHERE f.id = :id AND %s
                """.formatted(Scope.freelancer(user, "f")), user).param("id", id)
                .query((rs, i) -> new F(rs.getString("id"), rs.getString("jobTitle"), rs.getString("company"),
                        rs.getString("siret"), new UserView(rs.getString("userId"), rs.getString("name"),
                        rs.getString("email"), rs.getBoolean("active")))).optional();
        if (found.isEmpty()) return Optional.empty();
        F f = found.get();
        List<DocumentView> documents = jdbc.sql("""
                SELECT id, kind, file_name, size_bytes, uploaded_at, expires_at, has_file
                  FROM reporting_freelancer_documents WHERE freelancer_id = :id
                 ORDER BY kind ASC, expires_at DESC
                """).param("id", id)
                .query((rs, i) -> new DocumentView(rs.getString("id"), rs.getString("kind"), rs.getString("file_name"),
                        (Integer) rs.getObject("size_bytes"), rs.getTimestamp("uploaded_at").toInstant(),
                        rs.getObject("expires_at", LocalDate.class), rs.getBoolean("has_file"))).list();
        String contractScope = user.role() == Role.MANAGER ? Scope.mission(user, "m") : "TRUE";
        List<ContractView> contracts = sql("""
                SELECT c.id, c."startDate", c."endDate", c."dailyRateCents", c."overtimeHourlyRateCents",
                       c."onCallRateCents", c.currency, m.id AS "missionId", m.name AS "missionName",
                       coalesce(s.timesheet_count, 0) AS total, coalesce(s.submitted_count, 0) AS submitted
                  FROM "Contract" c JOIN "Mission" m ON m.id = c."missionId"
                  LEFT JOIN reporting_contract_submissions s ON s.contract_id = c.id
                 WHERE c."freelancerId" = :id AND %s
                 ORDER BY c."startDate" DESC
                """.formatted(contractScope), user).param("id", id)
                .query((rs, i) -> new ContractView(rs.getString("id"), rs.getObject("startDate", LocalDate.class),
                        rs.getObject("endDate", LocalDate.class), rs.getInt("dailyRateCents"),
                        rs.getInt("overtimeHourlyRateCents"), rs.getInt("onCallRateCents"), rs.getString("currency"),
                        new Named(rs.getString("missionId"), rs.getString("missionName")),
                        Map.of("timesheets", rs.getInt("total")), rs.getInt("submitted"))).list();
        return Optional.of(new FreelancerDetail(f.id(), f.jobTitle(), f.company(), f.siret(), f.user(), documents, contracts));
    }

    // ---------- « Mes missions » (freelance) ----------

    record MyContract(String id, LocalDate startDate, LocalDate endDate, int dailyRateCents, int overtimeHourlyRateCents,
                      int onCallRateCents, String currency, MyMission mission) {}

    record MyMission(String name, Named manager, List<MyPo> purchaseOrders) {}

    record MyPo(String id, String number, int budgetHalfDays, LocalDate endDate, int consumedHalfDays) {}

    List<MyContract> myContracts(String freelancerId) {
        record C(String id, LocalDate start, LocalDate end, int daily, int overtime, int onCall, String currency,
                 String missionId, String missionName, String managerId, String managerName) {}
        List<C> contracts = jdbc.sql("""
                SELECT c.id, c."startDate", c."endDate", c."dailyRateCents", c."overtimeHourlyRateCents", c."onCallRateCents",
                       c.currency, m.id AS "missionId", m.name AS "missionName", u.id AS "managerId", u.name AS "managerName"
                  FROM "Contract" c JOIN "Mission" m ON m.id = c."missionId" JOIN "User" u ON u.id = m."managerId"
                 WHERE c."freelancerId" = :id ORDER BY c."startDate" DESC
                """).param("id", freelancerId)
                .query((rs, i) -> new C(rs.getString("id"), rs.getObject("startDate", LocalDate.class),
                        rs.getObject("endDate", LocalDate.class), rs.getInt("dailyRateCents"),
                        rs.getInt("overtimeHourlyRateCents"), rs.getInt("onCallRateCents"), rs.getString("currency"),
                        rs.getString("missionId"), rs.getString("missionName"), rs.getString("managerId"),
                        rs.getString("managerName"))).list();
        Map<String, List<PoRef>> pos = posByMission(contracts.stream().map(C::missionId).distinct().toList());
        Map<String, Integer> consumed = consumption(pos.values().stream().flatMap(List::stream).map(PoRef::id).toList());
        return contracts.stream().map(c -> new MyContract(c.id(), c.start(), c.end(), c.daily(), c.overtime(), c.onCall(),
                c.currency(), new MyMission(c.missionName(), new Named(c.managerId(), c.managerName()),
                pos.getOrDefault(c.missionId(), List.of()).stream().map(p -> new MyPo(p.id(), p.number(),
                        p.budgetHalfDays(), p.end(), consumed.getOrDefault(p.id(), 0))).toList()))).toList();
    }

    // ---------- API du module ----------

    @Override
    public List<Assignment> assignmentsForMonth(String freelancerId, YearMonth month) {
        LocalDate first = month.atDay(1);
        LocalDate last = month.atEndOfMonth();
        record C(String id, LocalDate start, LocalDate end, Rates rates, String currency, String missionId,
                 String missionName, String country) {}
        List<C> contracts = jdbc.sql("""
                SELECT c.id, c."startDate", c."endDate", c."dailyRateCents", c."overtimeHourlyRateCents", c."onCallRateCents",
                       c.currency, m.id AS "missionId", m.name AS "missionName", m.country
                  FROM "Contract" c JOIN "Mission" m ON m.id = c."missionId"
                 WHERE c."freelancerId" = :id AND c."startDate" <= :last AND c."endDate" >= :first
                 ORDER BY c."startDate" ASC
                """).param("id", freelancerId).param("first", first).param("last", last)
                .query((rs, i) -> new C(rs.getString("id"), rs.getObject("startDate", LocalDate.class),
                        rs.getObject("endDate", LocalDate.class), new Rates(rs.getInt("dailyRateCents"),
                        rs.getInt("overtimeHourlyRateCents"), rs.getInt("onCallRateCents")), rs.getString("currency"),
                        rs.getString("missionId"), rs.getString("missionName"), rs.getString("country"))).list();
        Map<String, List<PoRef>> posByMission = new HashMap<>();
        if (!contracts.isEmpty()) {
            jdbc.sql("""
                    SELECT id, "missionId", number, "budgetHalfDays", "startDate", "endDate", currency
                      FROM "PurchaseOrder" WHERE "missionId" IN (:ids) AND "startDate" <= :last AND "endDate" >= :first
                     ORDER BY "startDate" ASC
                    """).param("ids", contracts.stream().map(C::missionId).distinct().toList())
                    .param("first", first).param("last", last)
                    .query((rs, i) -> new PoRef(rs.getString("id"), rs.getString("missionId"), rs.getString("number"),
                            rs.getInt("budgetHalfDays"), rs.getObject("startDate", LocalDate.class),
                            rs.getObject("endDate", LocalDate.class), rs.getString("currency")))
                    .list().forEach(p -> posByMission.computeIfAbsent(p.missionId(), k -> new ArrayList<>()).add(p));
        }
        Map<String, Assignment> byPo = new LinkedHashMap<>();
        for (C c : contracts) {
            for (PoRef po : posByMission.getOrDefault(c.missionId(), List.of())) {
                LocalDate start = max(first, max(c.start(), po.start()));
                LocalDate end = min(last, min(c.end(), po.end()));
                if (start.isAfter(end)) continue;
                Assignment existing = byPo.get(po.id());
                if (existing == null) {
                    byPo.put(po.id(), new Assignment(po.id(), po.number(), po.budgetHalfDays(), c.missionName(), c.country(),
                            c.currency(), List.of(new Period(start, end)), c.id(), c.rates(), false));
                } else {
                    List<Period> periods = new ArrayList<>(existing.periods());
                    periods.add(new Period(start, end));
                    byPo.put(po.id(), new Assignment(po.id(), po.number(), po.budgetHalfDays(), existing.missionName(),
                            existing.country(), existing.currency(), List.copyOf(periods), c.id(), c.rates(),
                            existing.mixedRates() || !existing.rates().equals(c.rates())));
                }
            }
        }
        return List.copyOf(byPo.values());
    }

    @Override
    public List<ContractPeriod> contractsInMonth(CurrentUser viewer, YearMonth month) {
        String where = viewer.role() == Role.FREELANCE
                ? "f.\"userId\" = :viewer"
                : Scope.mission(viewer, "m") + " AND u.active";
        return sql("""
                SELECT c."freelancerId", u.name, m.id AS "missionId", m.name AS "missionName", m.country,
                       c."startDate", c."endDate"
                  FROM "Contract" c JOIN "Mission" m ON m.id = c."missionId"
                  JOIN "Freelancer" f ON f.id = c."freelancerId" JOIN "User" u ON u.id = f."userId"
                 WHERE c."startDate" <= :last AND c."endDate" >= :first AND %s
                 ORDER BY c."startDate"
                """.formatted(where), viewer).param("first", month.atDay(1)).param("last", month.atEndOfMonth())
                .params(viewer.role() == Role.FREELANCE ? Map.of("viewer", viewer.id()) : Map.of())
                .query((rs, i) -> new ContractPeriod(rs.getString("freelancerId"), rs.getString("name"),
                        rs.getString("missionId"), rs.getString("missionName"), rs.getString("country"),
                        rs.getObject("startDate", LocalDate.class), rs.getObject("endDate", LocalDate.class))).list();
    }

    @Override
    public List<Contact> managersOf(String freelancerId, LocalDate start, LocalDate end) {
        return jdbc.sql("""
                SELECT DISTINCT u.name, u.email FROM "User" u
                 WHERE u.active AND EXISTS (SELECT 1 FROM "Mission" m JOIN "Contract" c ON c."missionId" = m.id
                        WHERE m."managerId" = u.id AND c."freelancerId" = :id AND c."startDate" <= :end AND c."endDate" >= :start)
                """).param("id", freelancerId).param("start", start).param("end", end)
                .query((rs, i) -> new Contact(rs.getString(1), rs.getString(2))).list();
    }

    @Override
    public boolean freelancerVisible(CurrentUser viewer, String freelancerId) {
        if (viewer.role() == Role.FREELANCE) return freelancerId.equals(viewer.freelancerId());
        return sql("SELECT count(*) FROM \"Freelancer\" f WHERE f.id = :id AND " + Scope.freelancer(viewer, "f"), viewer)
                .param("id", freelancerId).query(Integer.class).single() > 0;
    }

    @Override
    public String freelancerName(String freelancerId) {
        return jdbc.sql("SELECT u.name FROM \"Freelancer\" f JOIN \"User\" u ON u.id = f.\"userId\" WHERE f.id = :id")
                .param("id", freelancerId).query(String.class).optional().orElse("");
    }

    private static LocalDate max(LocalDate a, LocalDate b) { return a.isAfter(b) ? a : b; }
    private static LocalDate min(LocalDate a, LocalDate b) { return a.isBefore(b) ? a : b; }

    @Override
    public Optional<PurchaseOrderMission> purchaseOrderMission(String purchaseOrderId) {
        return jdbc.sql("""
                SELECT m.name AS mission, u.name, u.email, u.active FROM "PurchaseOrder" po
                  JOIN "Mission" m ON m.id = po."missionId" JOIN "User" u ON u.id = m."managerId"
                 WHERE po.id = :po
                """).param("po", purchaseOrderId)
                .query((rs, i) -> new PurchaseOrderMission(rs.getString("mission"),
                        new Contact(rs.getString("name"), rs.getString("email")), rs.getBoolean("active")))
                .optional();
    }

    @Override
    public Optional<Contact> freelancerContact(String freelancerId) {
        return jdbc.sql("SELECT u.name, u.email FROM \"Freelancer\" f JOIN \"User\" u ON u.id = f.\"userId\" WHERE f.id = :id")
                .param("id", freelancerId).query((rs, i) -> new Contact(rs.getString(1), rs.getString(2))).optional();
    }

    @Override
    public List<ExpectedTimesheet> expectedTimesheets(YearMonth month) {
        LocalDate first = month.atDay(1), last = month.atEndOfMonth();
        // Contrat ∩ BC ∩ mois non vide ; un seul CRA attendu par couple (freelance, BC), même avec plusieurs contrats.
        List<ExpectedTimesheet> rows = jdbc.sql("""
                SELECT c."freelancerId", u.name, u.email, m.name AS mission, po.id AS "poId"
                  FROM "Contract" c JOIN "Freelancer" f ON f.id = c."freelancerId" JOIN "User" u ON u.id = f."userId"
                  JOIN "Mission" m ON m.id = c."missionId" JOIN "PurchaseOrder" po ON po."missionId" = m.id
                 WHERE u.active AND c."startDate" <= :last AND c."endDate" >= :first
                   AND po."startDate" <= :last AND po."endDate" >= :first
                   AND greatest(c."startDate", po."startDate") <= least(c."endDate", po."endDate")
                 ORDER BY u.name, c."freelancerId", po.id
                """).param("first", first).param("last", last)
                .query((rs, i) -> new ExpectedTimesheet(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5))).list();
        Map<String, ExpectedTimesheet> unique = new LinkedHashMap<>();
        for (ExpectedTimesheet e : rows) unique.putIfAbsent(e.freelancerId() + ":" + e.purchaseOrderId(), e);
        return List.copyOf(unique.values());
    }

    @Override
    public Optional<PersonalData> personalData(String freelancerId) {
        CurrentUser.get().requirePersonalDataOf(freelancerId, null);
        record F(String id, String userId, String jobTitle, String company, String siret, Instant createdAt) {}
        Optional<F> found = jdbc.sql("""
                SELECT id, "userId", "jobTitle", company, siret, "createdAt" FROM "Freelancer" WHERE id = :id
                """).param("id", freelancerId)
                .query((rs, i) -> new F(rs.getString("id"), rs.getString("userId"), rs.getString("jobTitle"),
                        rs.getString("company"), rs.getString("siret"), rs.getTimestamp("createdAt").toInstant()))
                .optional();
        if (found.isEmpty()) return Optional.empty();
        F f = found.get();
        // Même lecture que Prisma (relation sans tri : ordre de la table), puis le nom des missions.
        record C(LocalDate start, LocalDate end, int daily, int overtime, int onCall, String currency, String missionId) {}
        List<C> rows = jdbc.sql("""
                SELECT "startDate", "endDate", "dailyRateCents", "overtimeHourlyRateCents", "onCallRateCents", currency,
                       "missionId"
                  FROM "Contract" WHERE "freelancerId" = :id
                """).param("id", freelancerId)
                .query((rs, i) -> new C(rs.getObject("startDate", LocalDate.class), rs.getObject("endDate", LocalDate.class),
                        rs.getInt("dailyRateCents"), rs.getInt("overtimeHourlyRateCents"), rs.getInt("onCallRateCents"),
                        rs.getString("currency"), rs.getString("missionId"))).list();
        Map<String, String> missions = new HashMap<>();
        if (!rows.isEmpty()) {
            jdbc.sql("SELECT id, name FROM \"Mission\" WHERE id IN (:ids)")
                    .param("ids", rows.stream().map(C::missionId).distinct().toList())
                    .query((rs, i) -> Map.entry(rs.getString(1), rs.getString(2))).list()
                    .forEach(e -> missions.put(e.getKey(), e.getValue()));
        }
        List<ContractData> contracts = rows.stream().map(c -> new ContractData(c.start(), c.end(), c.daily(), c.overtime(),
                c.onCall(), c.currency(), missions.get(c.missionId()))).toList();
        return Optional.of(new PersonalData(f.id(), f.userId(), f.jobTitle(), f.company(), f.siret(), f.createdAt(),
                contracts));
    }

    @Override
    public Optional<ContractSpan> contractSpan(String freelancerId) {
        return jdbc.sql("""
                SELECT min("startDate") AS first, max("endDate") AS last FROM "Contract" WHERE "freelancerId" = :id
                """).param("id", freelancerId)
                .query((rs, i) -> rs.getObject("first") == null ? null
                        : new ContractSpan(rs.getObject("first", LocalDate.class), rs.getObject("last", LocalDate.class)))
                .optional();
    }
}
