package com.freelancehub.absence;

import com.freelancehub.shared.Auditable;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Événements du module absence. {@code managers} : destinataires de l'avis (managers des missions en cours sur
 * la période). Module notification basculé (E6) : il envoie l'e-mail après commit ; sinon Next.js l'envoie lui-même à
 * partir de la réponse de l'API, tant que BACKEND_NOTIFICATION n'est pas « spring ».
 */
public final class AbsenceEvents {

    private AbsenceEvents() {}

    public record Recipient(String name, String email) {}

    public record AbsenceDeclared(String actorId, String absenceId, String freelancerId, String freelancerName, String kind,
                                  LocalDate start, LocalDate end, List<Recipient> managers) implements Auditable {
        public AuditEntry audit() { return new AuditEntry(actorId, "Absence", absenceId, "DECLARE", Map.of("kind", kind)); }
    }

    public record AbsenceCancelled(String actorId, String absenceId, String freelancerId, String freelancerName, String kind,
                                   LocalDate start, LocalDate end, List<Recipient> managers) implements Auditable {
        public AuditEntry audit() { return AuditEntry.of(actorId, "Absence", absenceId, "CANCEL"); }
    }
}
