package com.freelancehub.support;

import com.freelancehub.shared.Ids;
import com.freelancehub.shared.Role;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Données de test minimales, écrites en SQL (aucune dépendance aux classes internes des modules). */
public final class Fixtures {

    private final JdbcClient jdbc;

    public Fixtures(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public String user(String name, Role role) {
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "User" (id, email, name, role, "updatedAt")
                VALUES (:id, :email, :name, :role::"Role", now())
                """).param("id", id).param("email", id + "@test.local").param("name", name).param("role", role.name()).update();
        return id;
    }

    public String freelancer(String userId) {
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "Freelancer" (id, "userId", "jobTitle", "updatedAt") VALUES (:id, :user, 'Développeur', now())
                """).param("id", id).param("user", userId).update();
        return id;
    }

    public String mission(String name, String managerId, String country, String start, String end) {
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "Mission" (id, name, "managerId", country, "startDate", "endDate")
                VALUES (:id, :name, :m, :c, CAST(:s AS date), CAST(:e AS date))
                """).param("id", id).param("name", name).param("m", managerId).param("c", country).param("s", start)
                .param("e", end).update();
        return id;
    }

    public String purchaseOrder(String missionId, String number, int budgetHalfDays, String start, String end) {
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "PurchaseOrder" (id, number, "missionId", "budgetHalfDays", currency, "startDate", "endDate")
                VALUES (:id, :n, :m, :b, 'EUR', CAST(:s AS date), CAST(:e AS date))
                """).param("id", id).param("n", number).param("m", missionId).param("b", budgetHalfDays).param("s", start)
                .param("e", end).update();
        return id;
    }

    public String contract(String freelancerId, String missionId, int dailyRateCents, String start, String end) {
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "Contract" (id, "freelancerId", "missionId", "dailyRateCents", "overtimeHourlyRateCents",
                                        "onCallRateCents", currency, "startDate", "endDate")
                VALUES (:id, :f, :m, :d, 9000, 15000, 'EUR', CAST(:s AS date), CAST(:e AS date))
                """).param("id", id).param("f", freelancerId).param("m", missionId).param("d", dailyRateCents)
                .param("s", start).param("e", end).update();
        return id;
    }

    /** CRA soumis (consomme le BC, gèle les taux du contrat). */
    public String submittedTimesheet(String freelancerId, String poId, String contractId, String month, int workHalfDays) {
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "Timesheet" (id, "freelancerId", "purchaseOrderId", "contractId", month, status,
                                         "totalWorkHalfDays", "updatedAt")
                VALUES (:id, :f, :p, :c, CAST(:m AS date), 'SUBMITTED', :w, now())
                """).param("id", id).param("f", freelancerId).param("p", poId).param("c", contractId).param("m", month)
                .param("w", workHalfDays).update();
        return id;
    }

    /** CRA d'un statut quelconque (DRAFT, SUBMITTED, VALIDATED), sans jours. */
    public String timesheet(String freelancerId, String poId, String contractId, String month, String status, int workHalfDays) {
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "Timesheet" (id, "freelancerId", "purchaseOrderId", "contractId", month, status,
                                         "totalWorkHalfDays", "updatedAt")
                VALUES (:id, :f, :p, :c, CAST(:m AS date), CAST(:s AS "TimesheetStatus"), :w, now())
                """).param("id", id).param("f", freelancerId).param("p", poId).param("c", contractId).param("m", month)
                .param("s", status).param("w", workHalfDays).update();
        return id;
    }

    /** Pièce justificative sans fichier ({@code expiresAt} nul : sans expiration). */
    public String document(String freelancerId, String kind, String expiresAt) {
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "FreelancerDocument" (id, "freelancerId", kind, "expiresAt")
                VALUES (:id, :f, CAST(:k AS "DocumentKind"), CAST(:e AS date))
                """).param("id", id).param("f", freelancerId).param("k", kind).param("e", expiresAt).update();
        return id;
    }

    /** Compte d'e-mail choisi (en minuscules, comme les comptes provisionnés). */
    public String userWithEmail(String name, Role role, String email) {
        String id = Ids.newId();
        jdbc.sql("""
                INSERT INTO "User" (id, email, name, role, "updatedAt")
                VALUES (:id, :email, :name, :role::"Role", now())
                """).param("id", id).param("email", email).param("name", name).param("role", role.name()).update();
        return id;
    }

    /** Compte déjà lié à une identité Entra. */
    public void linkEntra(String userId, String oid) {
        jdbc.sql("UPDATE \"User\" SET \"entraOid\" = :oid WHERE id = :id").param("oid", oid).param("id", userId).update();
    }

    public String entraOid(String userId) {
        return jdbc.sql("SELECT \"entraOid\" FROM \"User\" WHERE id = :id").param("id", userId).query(String.class).list().getFirst();
    }

    /** Détails JSON (texte) des événements de sécurité d'une action, pour un acteur ({@code null} : anonymes), récents d'abord. */
    public java.util.List<String> securityPayloads(String action, String actorId) {
        return jdbc.sql("""
                SELECT payload::text FROM "AuditLog"
                 WHERE entity = 'Security' AND action = :a AND "entityId" = :e ORDER BY "createdAt" DESC, id DESC
                """).param("a", action).param("e", actorId == null ? "anonyme" : actorId).query(String.class).list();
    }

    public void deactivate(String userId) {
        jdbc.sql("UPDATE \"User\" SET active = false, \"deactivatedAt\" = now() WHERE id = :id").param("id", userId).update();
    }

    public int audits(String entity, String entityId, String action) {
        return jdbc.sql("SELECT count(*) FROM \"AuditLog\" WHERE entity = :e AND \"entityId\" = :id AND action = :a")
                .param("e", entity).param("id", entityId).param("a", action).query(Integer.class).single();
    }

    public int sessionVersion(String userId) {
        return jdbc.sql("SELECT \"sessionVersion\" FROM \"User\" WHERE id = :id").param("id", userId).query(Integer.class).single();
    }
}
