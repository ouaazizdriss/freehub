package com.freelancehub.calendar;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

/** Règles de calendrier pures (portage de {@code src/lib/domain/calendar.ts}). */
public final class BusinessCalendar {

    /** Fuseau métier : la « date du jour » des règles (rétroactivité, clôture). */
    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Casablanca");
    public static final int CLOSING_DAY = 5;

    private BusinessCalendar() {}

    public static LocalDate today() {
        return LocalDate.now(BUSINESS_ZONE);
    }

    public static boolean isWeekend(LocalDate d) {
        return d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    public static List<LocalDate> monthDates(YearMonth month) {
        return month.atDay(1).datesUntil(month.atEndOfMonth().plusDays(1)).toList();
    }

    /** Jours ouvrés : hors week-end et hors fériés du pays de la mission. */
    public static List<LocalDate> workingDays(YearMonth month, Set<LocalDate> holidays) {
        return monthDates(month).stream().filter(d -> !isWeekend(d) && !holidays.contains(d)).toList();
    }

    /** Date limite de dépôt : le 5 du mois suivant. */
    public static LocalDate closingDeadline(YearMonth month) {
        return month.plusMonths(1).atDay(CLOSING_DAY);
    }

    /** Période de clôture : jusqu'au 5 inclus, le mois précédent ; ensuite le mois en cours. */
    public static YearMonth closingPeriod(LocalDate today) {
        YearMonth current = YearMonth.from(today);
        return today.getDayOfMonth() <= CLOSING_DAY ? current.minusMonths(1) : current;
    }

    /** Nombre de jours de {@code from} à {@code to} (négatif si {@code to} est passé). */
    public static long daysBetween(LocalDate from, LocalDate to) {
        return ChronoUnit.DAYS.between(from, to);
    }
}
