package com.freelancehub.audit.internal;

import com.freelancehub.audit.AuditTrail;
import com.freelancehub.shared.CurrentUser;
import java.util.Collection;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lecture du journal pour l'export RGPD (même requête que {@code src/app/api/rgpd/export/route.ts}). */
@Service
class AuditTrailQueries implements AuditTrail {

    private final JdbcClient jdbc;

    AuditTrailQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Entry> personalTrail(String userId, Collection<String> subjectIds) {
        CurrentUser.get().requirePersonalDataOf(null, userId);
        List<String> ids = subjectIds.isEmpty() ? List.of("") : List.copyOf(subjectIds);
        return jdbc.sql("""
                SELECT "createdAt", entity, "entityId", action, payload::text AS payload, "actorId" FROM "AuditLog"
                 WHERE "actorId" = :user OR ("entityId" IN (:ids) AND entity <> 'Security')
                 ORDER BY "createdAt" ASC
                """).param("user", userId).param("ids", ids)
                .query((rs, i) -> new Entry(rs.getTimestamp("createdAt").toInstant(), rs.getString("entity"),
                        rs.getString("entityId"), rs.getString("action"), rs.getString("payload"), rs.getString("actorId")))
                .list();
    }
}
