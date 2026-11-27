package com.freelancehub.audit.internal;

import com.freelancehub.shared.Auditable;
import com.freelancehub.shared.Auditable.AuditEntry;
import com.freelancehub.shared.Ids;
import com.freelancehub.shared.SecurityEvent;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Journal d'audit. Écouteur synchrone : la ligne est écrite dans la transaction de l'émetteur (une transition
 * sans trace est impossible). Les événements de sécurité sont aussi écrits en JSON sur le journal applicatif,
 * pour la supervision, et ne font jamais échouer la requête (journalisation au mieux, comme Next.js).
 */
@Component
class AuditJournal {

    private static final Logger security = LoggerFactory.getLogger("security");

    private final JdbcClient jdbc;
    private final JsonMapper json;

    AuditJournal(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @EventListener
    void on(Auditable event) {
        write(event.audit());
    }

    @EventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void on(SecurityEvent event) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("level", "security");
        line.put("action", event.action());
        line.put("actorId", event.actorId());
        line.putAll(event.details());
        line.put("at", Instant.now().toString());
        security.warn(json.writeValueAsString(line));
        try {
            write(new AuditEntry(event.actorId(), "Security", event.actorId() == null ? "anonyme" : event.actorId(),
                    event.action(), event.details()));
        } catch (RuntimeException e) {
            security.warn("{\"level\":\"security\",\"action\":\"AUDIT_WRITE_FAILED\"}");
        }
    }

    /**
     * Événement de sécurité détecté par Next.js et transmis par le canal service (ADR-0030) : même ligne que
     * {@code securityEvent()} de Next.js (entité « Security », valeurs nulles conservées). Pas de ligne sur le journal
     * applicatif : Next.js l'a déjà écrite. Une erreur d'écriture est propagée (l'appelant l'ignore, au mieux).
     */
    void recordForwarded(String action, String actorId, Map<String, Object> details) {
        insert(actorId, "Security", actorId == null ? "anonyme" : actorId, action, details);
    }

    private void write(AuditEntry e) {
        insert(e.actorId(), e.entity(), e.entityId(), e.action(), e.payload());
    }

    private void insert(String actorId, String entity, String entityId, String action, Map<String, Object> payload) {
        jdbc.sql("""
                INSERT INTO "AuditLog" (id, "actorId", entity, "entityId", action, payload)
                VALUES (:id, :actor, :entity, :entityId, :action, CAST(:payload AS jsonb))
                """)
                .param("id", Ids.newId()).param("actor", actorId).param("entity", entity)
                .param("entityId", entityId).param("action", action)
                .param("payload", payload == null ? null : json.writeValueAsString(payload))
                .update();
    }
}
