package com.freelancehub.compliance;

import com.freelancehub.shared.Auditable;
import java.util.Map;

/** Événements du module compliance (même journal que Next.js). */
public final class ComplianceEvents {

    private ComplianceEvents() {}

    public record SignatureReplaced(String actorId, String freelancerId, String fileKey) implements Auditable {
        public AuditEntry audit() { return AuditEntry.of(actorId, "Signature", freelancerId, "UPLOAD"); }
    }

    public record DocumentUploaded(String actorId, String documentId, String freelancerId, String kind) implements Auditable {
        public AuditEntry audit() {
            return new AuditEntry(actorId, "FreelancerDocument", documentId, "UPLOAD", Map.of("kind", kind));
        }
    }
}
