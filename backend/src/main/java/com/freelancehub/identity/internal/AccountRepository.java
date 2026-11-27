package com.freelancehub.identity.internal;

import com.freelancehub.identity.Account;
import com.freelancehub.identity.Accounts;
import com.freelancehub.identity.IdentityEvents;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Ids;
import com.freelancehub.shared.Role;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class AccountRepository implements Accounts {

    private static final String SELECT = """
            SELECT u.id, u.name, u.email, u.role::text AS role, u.active, u."sessionVersion", u."sessionsRevokedAt",
                   f.id AS "freelancerId"
              FROM "User" u LEFT JOIN "Freelancer" f ON f."userId" = u.id
            """;

    /**
     * Compte désigné par un jeton Entra, avec la borne de révocation de ses sessions (E8-SEC-02, V16) : un jeton d'accès
     * Entra émis avant {@code sessionsRevokedAt} est refusé ; nulle tant qu'aucune session n'a été révoquée. Les
     * horodatages de la base sont en UTC sans fuseau (ADR-0028).
     */
    record EntraAccount(Account account, Instant sessionsRevokedAt) {

        /** Jeton émis avant la dernière révocation (ou sans date d'émission alors qu'une révocation a eu lieu). */
        boolean revokedFor(Instant issuedAt) {
            return sessionsRevokedAt != null && (issuedAt == null || issuedAt.isBefore(sessionsRevokedAt));
        }
    }

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    AccountRepository(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    @Override
    public Optional<Account> find(String userId) {
        return jdbc.sql(SELECT + " WHERE u.id = :id").param("id", userId).query(AccountRepository::map).optional();
    }

    /** Compte lié à une identité Entra ({@code oid}), avec sa borne de révocation (API métier, connexion). */
    Optional<EntraAccount> findEntraAccount(String oid) {
        return jdbc.sql(SELECT + " WHERE u.\"entraOid\" = :oid").param("oid", oid)
                .query((rs, i) -> new EntraAccount(map(rs, i), instant(rs.getObject("sessionsRevokedAt", LocalDateTime.class))))
                .optional();
    }

    /**
     * Nouvelle connexion Entra dont le jeton d'accès a été émis un peu avant la borne de révocation (horloge d'Entra,
     * iat antidaté ; tolérance vérifiée par {@link SignIn}) : borne ramenée à cet iat, pour que la nouvelle session reste
     * utilisable. Sans effet si la borne a changé entre-temps : une révocation concurrente l'emporte.
     */
    @Transactional
    void lowerSessionsRevokedAt(String userId, Instant expected, Instant issuedAt) {
        jdbc.sql("""
                UPDATE "User" SET "sessionsRevokedAt" = :iat, "updatedAt" = now()
                 WHERE id = :id AND "sessionsRevokedAt" = :expected
                """).param("iat", utc(issuedAt)).param("expected", utc(expected)).param("id", userId).update();
    }

    /** Connexion de démo : compte par e-mail (déjà en minuscules). */
    Optional<Account> findByEmail(String email) {
        return jdbc.sql(SELECT + " WHERE u.email = :email").param("email", email).query(AccountRepository::map).optional();
    }

    /** Comptes de démo proposés sur la page de connexion locale : actifs, par rôle puis par nom (comme Prisma). */
    List<Account> activeAccounts() {
        return jdbc.sql(SELECT + " WHERE u.active ORDER BY u.role, u.name").query(AccountRepository::map).list();
    }

    /**
     * Première connexion Entra (ADR-0030, comme {@code resolveEntraUser} de {@code src/auth.ts}) : liaison atomique et
     * définitive du compte actif, encore lié à aucune identité, qui porte cet e-mail. Publie
     * {@link IdentityEvents.AccountLinked} dans la transaction (e-mail au titulaire après commit, module notification).
     * Vide si aucun compte ne remplit les conditions.
     */
    @Transactional
    Optional<Account> linkEntra(String oid, String email) {
        List<String> ids = jdbc.sql("""
                UPDATE "User" SET "entraOid" = :oid, "updatedAt" = now()
                 WHERE email = :email AND "entraOid" IS NULL AND active
                RETURNING id
                """).param("oid", oid).param("email", email).query(String.class).list();
        if (ids.isEmpty()) return Optional.empty();
        if (ids.size() > 1) throw new IllegalStateException("Liaison Entra : e-mail non unique"); // annule la transaction
        events.publishEvent(new IdentityEvents.AccountLinked(ids.getFirst()));
        return find(ids.getFirst());
    }

    @Override
    public List<Account> activeWithRole(Role role) {
        return jdbc.sql(SELECT + " WHERE u.role = :role::\"Role\" AND u.active ORDER BY u.name")
                .param("role", role.name()).query(AccountRepository::map).list();
    }

    @Override
    @Transactional
    public String create(String name, String email, Role role) {
        String id = Ids.newId();
        try {
            jdbc.sql("""
                    INSERT INTO "User" (id, email, name, role, "updatedAt")
                    VALUES (:id, :email, :name, :role::"Role", now())
                    """).param("id", id).param("email", email.toLowerCase(Locale.ROOT)).param("name", name)
                    .param("role", role.name()).update();
        } catch (DuplicateKeyException e) {
            throw new ApiException.Conflict("Un compte existe déjà avec cet e-mail.");
        }
        return id;
    }

    @Override
    @Transactional
    public void rename(String userId, String name, String email) {
        try {
            int n = jdbc.sql("UPDATE \"User\" SET name = :name, email = :email, \"updatedAt\" = now() WHERE id = :id")
                    .param("name", name).param("email", email.toLowerCase(Locale.ROOT)).param("id", userId).update();
            if (n == 0) throw new ApiException.NotFound();
        } catch (DuplicateKeyException e) {
            throw new ApiException.Conflict("Un compte existe déjà avec cet e-mail.");
        }
    }

    @Override
    @Transactional
    public void setActive(String userId, boolean active) {
        int n = jdbc.sql("""
                UPDATE "User" SET active = :active,
                       "deactivatedAt" = CASE WHEN :active THEN NULL ELSE now() END,
                       "sessionVersion" = "sessionVersion" + 1, "sessionsRevokedAt" = now(), "updatedAt" = now()
                 WHERE id = :id
                """).param("active", active).param("id", userId).update();
        if (n == 0) throw new ApiException.NotFound();
    }

    @Override
    @Transactional
    public void revokeSessions(String userId) {
        revoke(userId);
    }

    /**
     * Révocation de toutes les sessions : version de session + 1 (jetons locaux, sessions Next.js) et borne de révocation
     * des jetons Entra (E8-SEC-02) ; {@code false} si le compte n'existe pas.
     */
    @Transactional
    boolean revoke(String userId) {
        return jdbc.sql("""
                UPDATE "User" SET "sessionVersion" = "sessionVersion" + 1, "sessionsRevokedAt" = now(), "updatedAt" = now()
                 WHERE id = :id
                """).param("id", userId).update() > 0;
    }

    @Override
    public Optional<PersonalData> personalData(String userId) {
        CurrentUser.get().requirePersonalDataOf(null, userId);
        return jdbc.sql("SELECT name, email, role::text AS role, active, \"createdAt\" FROM \"User\" WHERE id = :id")
                .param("id", userId)
                .query((rs, i) -> new PersonalData(rs.getString("name"), rs.getString("email"),
                        Role.valueOf(rs.getString("role")), rs.getBoolean("active"), rs.getTimestamp("createdAt").toInstant()))
                .optional();
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Account map(ResultSet rs, int row) throws SQLException {
        return new Account(rs.getString("id"), rs.getString("name"), rs.getString("email"),
                Role.valueOf(rs.getString("role")), rs.getBoolean("active"), rs.getInt("sessionVersion"),
                rs.getString("freelancerId"));
    }
}
