package com.freelancehub.referential.internal;

import com.freelancehub.identity.Accounts;
import com.freelancehub.referential.ReferentialEvents;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.Checks;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Ids;
import com.freelancehub.shared.Role;
import java.time.LocalDate;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Écritures du référentiel (portage de {@code src/app/(app)/freelances/actions.ts}, A-09 à A-15), réservées à
 * l'Admin. Mêmes règles et mêmes messages ; chaque écriture publie un événement audité dans la transaction.
 */
@Service
class ReferentialService {

    private final JdbcClient jdbc;
    private final Accounts accounts;
    private final ApplicationEventPublisher events;

    ReferentialService(JdbcClient jdbc, Accounts accounts, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.events = events;
    }

    private static CurrentUser editor() {
        return CurrentUser.get().require(Role.ADMIN);
    }

    // ---------- Freelances ----------

    record FreelancerInput(String name, String email, String jobTitle, String company, String siret) {}

    private static FreelancerInput validate(FreelancerInput in) {
        Checks c = new Checks();
        String name = Checks.trim(in.name());
        String email = Checks.trim(in.email()).toLowerCase(java.util.Locale.ROOT);
        String jobTitle = Checks.trim(in.jobTitle());
        String company = Checks.optional(in.company());
        String siret = Checks.optional(in.siret());
        c.require(name.length() >= 2 && name.length() <= 120, "name", "Nom obligatoire");
        c.require(email.length() <= 200 && email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"), "email", "E-mail invalide");
        c.require(jobTitle.length() >= 2 && jobTitle.length() <= 120, "jobTitle", "Intitulé du poste obligatoire");
        c.require(company == null || company.length() <= 160, "company", "160 caractères maximum");
        c.require(siret == null || siret.matches("^\\d{14}$"), "siret", "SIRET : 14 chiffres");
        c.throwIfAny();
        return new FreelancerInput(name, email, jobTitle, company, siret);
    }

    @Transactional
    String createFreelancer(FreelancerInput raw) {
        CurrentUser user = editor();
        FreelancerInput in = validate(raw);
        String userId = accounts.create(in.name(), in.email(), Role.FREELANCE);
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "Freelancer" (id, "userId", "jobTitle", company, siret, "updatedAt")
                VALUES (:id, :user, :jobTitle, :company, :siret, now())
                """).param("id", id).param("user", userId).param("jobTitle", in.jobTitle())
                .param("company", in.company()).param("siret", in.siret()).update();
        events.publishEvent(new ReferentialEvents.FreelancerCreated(user.id(), id, userId));
        return id;
    }

    @Transactional
    void updateFreelancer(String id, FreelancerInput raw) {
        CurrentUser user = editor();
        FreelancerInput in = validate(raw);
        String userId = userOf(id).orElseThrow(ApiException.NotFound::new);
        jdbc.sql("""
                UPDATE "Freelancer" SET "jobTitle" = :jobTitle, company = :company, siret = :siret, "updatedAt" = now()
                 WHERE id = :id
                """).param("jobTitle", in.jobTitle()).param("company", in.company()).param("siret", in.siret())
                .param("id", id).update();
        accounts.rename(userId, in.name(), in.email());
        events.publishEvent(new ReferentialEvents.FreelancerUpdated(user.id(), id));
    }

    /** Désactivation (départ) : identity révoque les sessions dans la même transaction (ADR-0024). */
    @Transactional
    void setActive(String id, boolean active) {
        CurrentUser user = editor();
        String userId = userOf(id).orElseThrow(ApiException.NotFound::new);
        accounts.setActive(userId, active);
        events.publishEvent(active
                ? new ReferentialEvents.FreelancerReactivated(user.id(), id, userId)
                : new ReferentialEvents.FreelancerDeactivated(user.id(), id, userId));
    }

    private Optional<String> userOf(String freelancerId) {
        return jdbc.sql("SELECT \"userId\" FROM \"Freelancer\" WHERE id = :id").param("id", freelancerId)
                .query(String.class).optional();
    }

    // ---------- Missions et bons de commande ----------

    record MissionInput(String name, String managerId, String country, String startDate, String endDate) {}

    @Transactional
    String createMission(MissionInput in) {
        CurrentUser user = editor();
        Checks c = new Checks();
        String name = Checks.trim(in.name());
        c.require(name.length() >= 2 && name.length() <= 120, "name", "Nom obligatoire");
        c.require(!Checks.trim(in.managerId()).isEmpty(), "managerId", "Manager obligatoire");
        c.require("MA".equals(in.country()) || "FR".equals(in.country()), "country", "Pays non géré");
        LocalDate start = c.date(in.startDate(), "startDate");
        LocalDate end = c.date(in.endDate(), "endDate");
        if (start != null && end != null) c.require(!end.isBefore(start), "endDate", "La fin précède le début");
        c.throwIfAny();
        boolean manager = jdbc.sql("SELECT count(*) FROM \"User\" WHERE id = :id AND role = 'MANAGER' AND active")
                .param("id", in.managerId()).query(Integer.class).single() > 0;
        if (!manager) throw Checks.fieldProblem("Manager introuvable.", "managerId", "Manager introuvable");
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "Mission" (id, name, "managerId", country, "startDate", "endDate")
                VALUES (:id, :name, :manager, :country, :start, :end)
                """).param("id", id).param("name", name).param("manager", in.managerId()).param("country", in.country())
                .param("start", start).param("end", end).update();
        events.publishEvent(new ReferentialEvents.MissionCreated(user.id(), id));
        return id;
    }

    record PurchaseOrderInput(String missionId, String number, Double budgetDays, String currency, String startDate,
                              String endDate) {}

    @Transactional
    String createPurchaseOrder(PurchaseOrderInput in) {
        CurrentUser user = editor();
        Checks c = new Checks();
        String number = Checks.trim(in.number());
        c.require(!Checks.trim(in.missionId()).isEmpty(), "missionId", "Mission obligatoire");
        c.require(number.length() <= 40 && number.matches("^[A-Za-z0-9][A-Za-z0-9-_/]*$"), "number",
                "Numéro : lettres, chiffres, - _ /");
        Double days = in.budgetDays();
        c.require(days != null && days > 0, "budgetDays", "Budget > 0");
        c.require(days == null || days <= 10_000, "budgetDays", "Budget trop élevé");
        c.require(days == null || Math.abs(days * 2 - Math.rint(days * 2)) < 1e-9, "budgetDays", "Par demi-journée");
        c.require("EUR".equals(in.currency()) || "MAD".equals(in.currency()), "currency", "Devise non gérée");
        LocalDate start = c.date(in.startDate(), "startDate");
        LocalDate end = c.date(in.endDate(), "endDate");
        if (start != null && end != null) c.require(!end.isBefore(start), "endDate", "La fin précède le début");
        c.throwIfAny();
        MissionDates mission = missionDates(in.missionId()).orElseThrow(() -> new ApiException.Validation("Mission introuvable."));
        if (start.isBefore(mission.start()) || end.isAfter(mission.end())) {
            throw Checks.fieldProblem("Le bon de commande doit être compris dans les dates de la mission.", "endDate", "Hors mission");
        }
        String id = Ids.newId();
        try {
            jdbc.sql("""
                    INSERT INTO "PurchaseOrder" (id, number, "missionId", "budgetHalfDays", currency, "startDate", "endDate")
                    VALUES (:id, :number, :mission, :budget, :currency, :start, :end)
                    """).param("id", id).param("number", number.toUpperCase(java.util.Locale.ROOT))
                    .param("mission", in.missionId()).param("budget", (int) Math.round(days * 2))
                    .param("currency", in.currency()).param("start", start).param("end", end).update();
        } catch (DuplicateKeyException e) {
            throw new ApiException.Conflict("Ce numéro de bon de commande existe déjà.");
        }
        events.publishEvent(new ReferentialEvents.PurchaseOrderCreated(user.id(), id));
        return id;
    }

    private record MissionDates(LocalDate start, LocalDate end) {}

    private Optional<MissionDates> missionDates(String missionId) {
        return jdbc.sql("SELECT \"startDate\", \"endDate\" FROM \"Mission\" WHERE id = :id").param("id", missionId)
                .query((rs, i) -> new MissionDates(rs.getObject(1, LocalDate.class), rs.getObject(2, LocalDate.class)))
                .optional();
    }

    // ---------- Contrats ----------

    record ContractInput(String freelancerId, String missionId, Integer dailyRateCents, Integer overtimeRateCents,
                         Integer onCallRateCents, String currency, String startDate, String endDate) {}

    private static boolean amount(Integer cents) {
        return cents != null && cents >= 0 && cents <= 10_000_000;
    }

    /** Sérialise les écritures de contrats d'un freelance sur une mission (contrôle de chevauchement fiable). */
    private void lockContracts(String freelancerId, String missionId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:key))").param("key", "contract:" + freelancerId + ":" + missionId)
                .query().singleRow();
    }

    @Transactional
    String createContract(ContractInput in) {
        CurrentUser user = editor();
        Checks c = new Checks();
        c.require(!Checks.trim(in.freelancerId()).isEmpty(), "freelancerId", "Freelance obligatoire");
        c.require(!Checks.trim(in.missionId()).isEmpty(), "missionId", "Mission obligatoire");
        c.require(amount(in.dailyRateCents()), "dailyRate", "Montant invalide (0 à 100 000)");
        c.require(in.dailyRateCents() == null || in.dailyRateCents() > 0, "dailyRate", "TJM obligatoire");
        c.require(amount(in.overtimeRateCents()), "overtimeRate", "Montant invalide (0 à 100 000)");
        c.require(amount(in.onCallRateCents()), "onCallRate", "Montant invalide (0 à 100 000)");
        c.require("EUR".equals(in.currency()) || "MAD".equals(in.currency()), "currency", "Devise non gérée");
        LocalDate start = c.date(in.startDate(), "startDate");
        LocalDate end = c.date(in.endDate(), "endDate");
        if (start != null && end != null) c.require(!end.isBefore(start), "endDate", "La fin précède le début");
        c.throwIfAny();
        Optional<MissionDates> mission = missionDates(in.missionId());
        boolean freelancer = jdbc.sql("SELECT count(*) FROM \"Freelancer\" WHERE id = :id").param("id", in.freelancerId())
                .query(Integer.class).single() > 0;
        if (mission.isEmpty() || !freelancer) throw new ApiException.Validation("Mission ou freelance introuvable.");
        if (start.isBefore(mission.get().start()) || end.isAfter(mission.get().end())) {
            throw Checks.fieldProblem("Le contrat doit être compris dans les dates de la mission.", "endDate", "Hors mission");
        }
        boolean otherCurrency = jdbc.sql("SELECT count(*) FROM \"PurchaseOrder\" WHERE \"missionId\" = :id AND currency <> :cur")
                .param("id", in.missionId()).param("cur", in.currency()).query(Integer.class).single() > 0;
        if (otherCurrency) {
            throw Checks.fieldProblem("La devise du contrat doit être celle des bons de commande de la mission.",
                    "currency", "Devise différente du PO");
        }
        lockContracts(in.freelancerId(), in.missionId());
        int overlap = jdbc.sql("""
                SELECT count(*) FROM "Contract"
                 WHERE "freelancerId" = :f AND "missionId" = :m AND "startDate" <= :end AND "endDate" >= :start
                """).param("f", in.freelancerId()).param("m", in.missionId()).param("start", start).param("end", end)
                .query(Integer.class).single();
        if (overlap > 0) throw new ApiException.Conflict("Un contrat couvre déjà tout ou partie de cette période sur cette mission.");
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "Contract" (id, "freelancerId", "missionId", "dailyRateCents", "overtimeHourlyRateCents",
                                        "onCallRateCents", currency, "startDate", "endDate")
                VALUES (:id, :f, :m, :daily, :overtime, :onCall, :cur, :start, :end)
                """).param("id", id).param("f", in.freelancerId()).param("m", in.missionId())
                .param("daily", in.dailyRateCents()).param("overtime", in.overtimeRateCents())
                .param("onCall", in.onCallRateCents()).param("cur", in.currency()).param("start", start).param("end", end)
                .update();
        events.publishEvent(new ReferentialEvents.ContractCreated(user.id(), id, in.dailyRateCents()));
        return id;
    }

    record ContractUpdate(String endDate, Integer dailyRateCents, Integer overtimeRateCents, Integer onCallRateCents) {}

    private static final String RATES_FROZEN =
            "Des CRA ont été soumis sur ce contrat : créez un nouveau contrat (avenant) pour changer les taux.";

    /**
     * Fin modifiable (prolongation, fin anticipée) ; taux gelés dès qu'un CRA est soumis sur le contrat. Le verrou
     * de la ligne contrat est aussi pris par la soumission d'un CRA : pas de soumission entre contrôle et écriture.
     */
    @Transactional
    void updateContract(String id, ContractUpdate in) {
        CurrentUser user = editor();
        Checks c = new Checks();
        LocalDate end = c.date(in.endDate(), "endDate");
        c.require(amount(in.dailyRateCents()), "dailyRate", "Montant invalide (0 à 100 000)");
        c.require(amount(in.overtimeRateCents()), "overtimeRate", "Montant invalide (0 à 100 000)");
        c.require(amount(in.onCallRateCents()), "onCallRate", "Montant invalide (0 à 100 000)");
        c.throwIfAny();
        record K(String freelancerId, String missionId, LocalDate start, int daily, int overtime, int onCall,
                 LocalDate missionEnd) {}
        K k = jdbc.sql("""
                SELECT c."freelancerId", c."missionId", c."startDate", c."dailyRateCents", c."overtimeHourlyRateCents",
                       c."onCallRateCents", m."endDate" AS "missionEnd"
                  FROM "Contract" c JOIN "Mission" m ON m.id = c."missionId" WHERE c.id = :id
                """).param("id", id)
                .query((rs, i) -> new K(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class), rs.getInt(4),
                        rs.getInt(5), rs.getInt(6), rs.getObject(7, LocalDate.class)))
                .optional().orElseThrow(() -> new ApiException.Validation("Contrat introuvable."));
        if (end.isBefore(k.start())) throw Checks.fieldProblem("La fin précède le début.", "endDate", "Avant le début");
        if (end.isAfter(k.missionEnd())) throw Checks.fieldProblem("Au-delà de la fin de mission.", "endDate", "Hors mission");
        boolean ratesChanged = in.dailyRateCents() != k.daily() || in.overtimeRateCents() != k.overtime()
                || in.onCallRateCents() != k.onCall();
        if (in.dailyRateCents() <= 0) throw Checks.fieldProblem("TJM obligatoire.", "dailyRate", "TJM obligatoire");
        lockContracts(k.freelancerId(), k.missionId());
        jdbc.sql("SELECT id FROM \"Contract\" WHERE id = :id FOR UPDATE").param("id", id).query().singleRow();
        record S(int submitted, LocalDate lastMonth) {}
        S s = jdbc.sql("SELECT submitted_count, last_month FROM reporting_contract_submissions WHERE contract_id = :id")
                .param("id", id).query((rs, i) -> new S(rs.getInt(1), rs.getObject(2, LocalDate.class)))
                .optional().orElse(new S(0, null));
        if (ratesChanged && s.submitted() > 0) throw Checks.fieldProblem(RATES_FROZEN, "endDate", RATES_FROZEN);
        int overlap = jdbc.sql("""
                SELECT count(*) FROM "Contract" WHERE id <> :id AND "freelancerId" = :f AND "missionId" = :m
                   AND "startDate" <= :end AND "endDate" >= :start
                """).param("id", id).param("f", k.freelancerId()).param("m", k.missionId()).param("end", end)
                .param("start", k.start()).query(Integer.class).single();
        if (overlap > 0) {
            String m = "Cette date ferait chevaucher un autre contrat sur la même mission.";
            throw Checks.fieldProblem(m, "endDate", m);
        }
        if (s.lastMonth() != null && end.isBefore(s.lastMonth())) {
            String m = "Un CRA a été soumis après cette date : la fin du contrat ne peut pas être avancée avant.";
            throw Checks.fieldProblem(m, "endDate", m);
        }
        jdbc.sql("""
                UPDATE "Contract" SET "endDate" = :end, "dailyRateCents" = :daily, "overtimeHourlyRateCents" = :overtime,
                       "onCallRateCents" = :onCall WHERE id = :id
                """).param("end", end).param("daily", in.dailyRateCents()).param("overtime", in.overtimeRateCents())
                .param("onCall", in.onCallRateCents()).param("id", id).update();
        events.publishEvent(new ReferentialEvents.ContractChanged(user.id(), id, end.toString(), ratesChanged));
    }
}
