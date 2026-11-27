package com.freelancehub.referential;

import com.freelancehub.shared.Auditable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Événements du référentiel. Chacun produit la même ligne de journal que l'application Next.js
 * ({@code freelances/actions.ts}, helper {@code audit()}) ; la création d'un freelance ne copie plus l'e-mail
 * en clair dans le journal (catalogue 2.5).
 */
public final class ReferentialEvents {

    private ReferentialEvents() {}

    public record FreelancerCreated(String actorId, String freelancerId, String userId) implements Auditable {
        public AuditEntry audit() { return AuditEntry.of(actorId, "Freelancer", freelancerId, "CREATE"); }
    }

    public record FreelancerUpdated(String actorId, String freelancerId) implements Auditable {
        public AuditEntry audit() { return AuditEntry.of(actorId, "Freelancer", freelancerId, "UPDATE"); }
    }

    /** Désactivation (départ) : sessions révoquées par identity dans la même transaction (ADR-0024). */
    public record FreelancerDeactivated(String actorId, String freelancerId, String userId) implements Auditable {
        public AuditEntry audit() { return AuditEntry.of(actorId, "Freelancer", freelancerId, "DEACTIVATE"); }
    }

    public record FreelancerReactivated(String actorId, String freelancerId, String userId) implements Auditable {
        public AuditEntry audit() { return AuditEntry.of(actorId, "Freelancer", freelancerId, "ACTIVATE"); }
    }

    public record MissionCreated(String actorId, String missionId) implements Auditable {
        public AuditEntry audit() { return AuditEntry.of(actorId, "Mission", missionId, "CREATE"); }
    }

    public record PurchaseOrderCreated(String actorId, String purchaseOrderId) implements Auditable {
        public AuditEntry audit() { return AuditEntry.of(actorId, "PurchaseOrder", purchaseOrderId, "CREATE"); }
    }

    public record ContractCreated(String actorId, String contractId, int dailyRateCents) implements Auditable {
        public AuditEntry audit() {
            return new AuditEntry(actorId, "Contract", contractId, "CREATE", Map.of("dailyRateCents", dailyRateCents));
        }
    }

    public record ContractChanged(String actorId, String contractId, String endDate, boolean ratesChanged) implements Auditable {
        public AuditEntry audit() {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("endDate", endDate);
            payload.put("ratesChanged", ratesChanged);
            return new AuditEntry(actorId, "Contract", contractId, "UPDATE", payload);
        }
    }
}
