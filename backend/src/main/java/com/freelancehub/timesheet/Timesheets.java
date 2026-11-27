package com.freelancehub.timesheet;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * API du module timesheet pour les e-mails (notification, E6) : lectures système, appelées après commit sans
 * utilisateur, jamais exposées telles quelles par un contrôleur. Et pour l'export RGPD (gdpr, E7), avec contrôle de
 * l'utilisateur.
 */
public interface Timesheets {

    /** Imputation d'un CRA (freelance, bon de commande, mois) ; vide s'il n'existe plus. */
    Optional<TimesheetRef> find(String timesheetId);

    /** Couples (freelance, BC) dont le CRA du mois est soumis ou validé : les autres restent à déposer (relances). */
    Set<Lodged> lodged(YearMonth month);

    /**
     * Export RGPD (gdpr) : CRA du freelance par mois croissant, avec leurs jours, pour lui-même ou l'Admin
     * ({@code CurrentUser.requirePersonalDataOf}).
     */
    List<PersonalData> personalData(String freelancerId);

    record TimesheetRef(String id, String freelancerId, String purchaseOrderId, YearMonth month) {}

    /** Champs de l'export, dans l'ordre de {@code src/app/api/rgpd/export/route.ts}. */
    record PersonalData(String id, LocalDate month, String status, Integer dailyRateCents, Integer overtimeHourlyRateCents,
                        Integer onCallRateCents, int totalAbsenceHalfDays, Instant submittedAt, Instant validatedAt,
                        String rejectionReason, int totalWorkHalfDays, int totalOvertimeHours, int totalOnCall,
                        int totalAmountCents, String authCode, String purchaseOrderNumber, List<Day> days) {}

    record Day(LocalDate date, int workHalfDays, int absenceHalfDays, String half, int overtimeHours, boolean onCall,
               String comment, String exceptionReason) {}

    record Lodged(String freelancerId, String purchaseOrderId) {}
}
