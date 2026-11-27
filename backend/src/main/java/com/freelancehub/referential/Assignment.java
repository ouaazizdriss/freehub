package com.freelancehub.referential;

import java.time.LocalDate;
import java.util.List;

/**
 * Imputation possible d'un freelance sur un mois : une par bon de commande (portage d'{@code assignmentsForMonth}).
 * Périodes saisissables = mois ∩ contrat ∩ BC, pour chaque contrat ; le contrat de référence est le plus récent.
 */
public record Assignment(String poId, String poNumber, int poBudgetHalfDays, String missionName, String country,
                         String currency, List<Period> periods, String contractId, Rates rates, boolean mixedRates) {

    public record Period(LocalDate start, LocalDate end) {
        public boolean contains(LocalDate d) {
            return !d.isBefore(start) && !d.isAfter(end);
        }
    }

    public record Rates(int dailyRateCents, int overtimeHourlyRateCents, int onCallRateCents) {}
}
