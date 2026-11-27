package com.freelancehub.absence;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * API du module absence : absences déclarées d'un freelance qui touchent un mois (écran de saisie du CRA) ; export RGPD
 * (gdpr, E7).
 */
public interface Absences {

    List<Range> declaredInMonth(String freelancerId, YearMonth month);

    /**
     * Export RGPD : absences du freelance (ordre de la table, comme Prisma), pour lui-même ou l'Admin
     * ({@code CurrentUser.requirePersonalDataOf}).
     */
    List<PersonalData> personalData(String freelancerId);

    record Range(LocalDate start, LocalDate end) {}

    record PersonalData(String id, String kind, LocalDate startDate, LocalDate endDate, String comment, Instant createdAt) {}
}
