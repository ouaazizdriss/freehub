package com.freelancehub.audit;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** API du module audit pour l'export RGPD (gdpr, E7) : journal des actions qui concernent une personne. */
public interface AuditTrail {

    /**
     * Actions de la personne (événements de sécurité compris, avec leurs détails) et actions de tiers sur ses objets
     * ({@code subjectIds} : sa fiche, ses CRA, absences et pièces ; hors événements de sécurité), par date croissante.
     * Pour la personne elle-même ou l'Admin ({@code CurrentUser.requirePersonalDataOf}).
     */
    List<Entry> personalTrail(String userId, Collection<String> subjectIds);

    /** {@code payload} : JSON brut de la colonne jsonb, ou nul. */
    record Entry(Instant createdAt, String entity, String entityId, String action, String payload, String actorId) {}
}
