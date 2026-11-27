package com.freelancehub.timesheet;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Document d'un CRA (contenu du PDF et de l'Excel), portage de {@code TimesheetDocument}
 * ({@code src/lib/documents/content.ts}). Pour un CRA soumis ou validé, tout vient de l'instantané et des valeurs
 * figées ; pour un brouillon, du référentiel courant (aperçu).
 */
public record SealedDocument(
        String id, String status, int year, int month1,
        String freelancerName, String company, String missionName, String poNumber, String managerName,
        String currency, String signatureHash, String validatedByName,
        Rates rates, Totals totals, List<Day> days, List<HolidayLabel> holidays,
        Instant submittedAt, Instant validatedAt, String authCode, String signatureKey) {

    public record Rates(int dailyRateCents, int overtimeHourlyRateCents, int onCallRateCents) {}

    public record Totals(int workHalfDays, int absenceHalfDays, int overtimeHours, int onCall, long amountCents) {}

    public record Day(LocalDate date, int workHalfDays, int absenceHalfDays, String half, int overtimeHours,
                      boolean onCall, String comment, String exceptionReason) {}

    public record HolidayLabel(LocalDate date, String label) {}
}
