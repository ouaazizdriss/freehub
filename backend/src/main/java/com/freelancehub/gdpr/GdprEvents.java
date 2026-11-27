package com.freelancehub.gdpr;

import com.freelancehub.shared.Auditable;

/** Événements du module gdpr : même ligne de journal que {@code src/app/api/rgpd/export/route.ts}. */
public final class GdprEvents {

    private GdprEvents() {}

    /** Export des données personnelles d'un freelance (par lui-même ou par l'Admin). */
    public record PersonalDataExported(String actorId, String freelancerId) implements Auditable {
        @Override
        public AuditEntry audit() {
            return AuditEntry.of(actorId, "Freelancer", freelancerId, "RGPD_EXPORT");
        }
    }
}
