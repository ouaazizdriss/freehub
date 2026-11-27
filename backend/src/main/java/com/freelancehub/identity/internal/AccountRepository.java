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
            SELECT u.id, u.name, u.email, u.role::text AS role, u.active, u."sessionVersion", f.id AS "freelancerId"
              FROM "User" u LEFT JOIN "Freelancer" f ON f."userId" = u.id
            """;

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

    Optional<Account> findByEntraOid(String oid) {
        return jdbc.sql(SELECT + " WHERE u.\"entraOid\" = :oid").param("oid", oid).query(AccountRepository::map).optional();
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
                       "sessionVersion" = "sessionVersion" + 1, "updatedAt" = now()
                 WHERE id = :id
                """).param("active", active).param("id", userId).update();
        if (n == 0) throw new ApiException.NotFound();
    }

    @Override
    @Transactional
    public void revokeSessions(String userId) {
        revoke(userId);
    }

    /** Révocation de toutes les sessions ; {@code false} si le compte n'existe pas. */
    @Transactional
    boolean revoke(String userId) {
        return jdbc.sql("UPDATE \"User\" SET \"sessionVersion\" = \"sessionVersion\" + 1, \"updatedAt\" = now() WHERE id = :id")
                .param("id", userId).update() > 0;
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

    private static Account map(ResultSet rs, int row) throws SQLException {
        return new Account(rs.getString("id"), rs.getString("name"), rs.getString("email"),
                Role.valueOf(rs.getString("role")), rs.getBoolean("active"), rs.getInt("sessionVersion"),
                rs.getString("freelancerId"));
    }
}
