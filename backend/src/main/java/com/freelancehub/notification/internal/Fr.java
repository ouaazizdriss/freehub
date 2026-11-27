package com.freelancehub.notification.internal;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;

/**
 * Formats français des e-mails, identiques à {@code formatMonth} et {@code formatLongDate} de
 * {@code src/lib/domain/calendar.ts} ({@code Intl} fr-FR) et aux libellés {@code ABSENCE_LABELS}.
 */
final class Fr {

    private static final String[] MONTHS = {"janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août",
            "septembre", "octobre", "novembre", "décembre"};

    static final Map<String, String> ABSENCE_LABELS = Map.of("LEAVE", "Congé", "UNAVAILABLE", "Indisponibilité",
            "SICK", "Arrêt maladie");

    private Fr() {}

    /** « novembre 2026 » */
    static String month(YearMonth month) {
        return MONTHS[month.getMonthValue() - 1] + " " + month.getYear();
    }

    /** « 5 décembre » */
    static String longDate(LocalDate date) {
        return date.getDayOfMonth() + " " + MONTHS[date.getMonthValue() - 1];
    }

    static String absenceLabel(String kind) {
        return ABSENCE_LABELS.getOrDefault(kind, String.valueOf(kind));
    }
}
