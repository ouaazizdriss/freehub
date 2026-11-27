package com.freelancehub.shared;

import java.util.Map;

/**
 * Événement métier qui laisse une trace dans le journal d'audit (table "AuditLog"). Le module audit écoute ce
 * type de façon générique, dans la transaction de l'émetteur : il ne dépend d'aucun module métier.
 */
public interface Auditable {

    AuditEntry audit();

    /** Ligne du journal, au même format que l'application Next.js (entité, identifiant, action, détails). */
    record AuditEntry(String actorId, String entity, String entityId, String action, Map<String, Object> payload) {

        public AuditEntry {
            payload = payload == null ? null : Map.copyOf(payload);
        }

        public static AuditEntry of(String actorId, String entity, String entityId, String action) {
            return new AuditEntry(actorId, entity, entityId, action, null);
        }
    }
}
