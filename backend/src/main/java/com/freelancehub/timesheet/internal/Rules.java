package com.freelancehub.timesheet.internal;

import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.referential.Assignment.Period;
import com.freelancehub.referential.Assignment.Rates;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Règles du CRA, pures (portage de {@code src/lib/domain/timesheet.ts}, {@code cra-editor.ts} et
 * {@code attention.ts}) : contrôles d'une journée, totaux, contrôles de soumission, points d'attention.
 * Unités : demi-journées et centimes, entiers.
 */
final class Rules {

    static final int MAX_OVERTIME_HOURS_PER_DAY = 6;
    static final int MAX_COMMENT_LENGTH = 500;
    static final int MIN_REJECTION_REASON = 10;
    static final int MAX_REJECTION_REASON = 1000;
    static final int OVERTIME_HOURS_PER_MONTH = 6;
    static final double PO_TIGHT_RATIO = 0.85;
    static final double AMOUNT_VARIATION_RATIO = 0.25;

    private Rules() {}

    /** Journée éditée et persistée ; {@code half} : "AM", "PM" ou null. */
    record Day(LocalDate date, int workHalfDays, int absenceHalfDays, String half, int overtimeHours, boolean onCall,
               String comment, String exceptionReason) {}

    record Totals(int workHalfDays, int absenceHalfDays, int overtimeHours, int onCall, long amountCents) {}

    record Issue(String code, LocalDate date, Integer count) {
        static Issue of(String code) { return new Issue(code, null, null); }
        static Issue at(String code, LocalDate date) { return new Issue(code, date, null); }
    }

    record Check(List<Issue> errors, List<Issue> warnings) {}

    record AttentionPoint(String level, String code, String text, List<LocalDate> dates) {}

    /** Contrôles d'écriture d'un brouillon (le reste n'est bloquant qu'à la soumission). */
    static final Set<String> HARD_ISSUES = Set.of("HALF_DAYS_RANGE", "HALF_DAYS_EXCEED_DAY", "OVERTIME_RANGE",
            "OVERTIME_WITHOUT_WORK", "OUTSIDE_MONTH", "OUTSIDE_CONTRACT", "DUPLICATE_DATE", "COMMENT_TOO_LONG",
            "FUTURE_MONTH");

    static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    static boolean isBlank(Day d) {
        return d.workHalfDays() == 0 && d.absenceHalfDays() == 0 && d.overtimeHours() == 0 && !d.onCall()
                && blank(d.comment()) && blank(d.exceptionReason());
    }

    static boolean inPeriod(LocalDate d, List<Period> periods) {
        return periods.stream().anyMatch(p -> p.contains(d));
    }

    static List<String> validateDay(Day day, boolean isWeekend, boolean isHoliday) {
        List<String> issues = new ArrayList<>();
        boolean inRange = day.workHalfDays() >= 0 && day.workHalfDays() <= 2 && day.absenceHalfDays() >= 0 && day.absenceHalfDays() <= 2;
        if (!inRange) issues.add("HALF_DAYS_RANGE");
        if (day.workHalfDays() + day.absenceHalfDays() > 2) issues.add("HALF_DAYS_EXCEED_DAY");
        if (day.overtimeHours() < 0 || day.overtimeHours() > MAX_OVERTIME_HOURS_PER_DAY) issues.add("OVERTIME_RANGE");
        if (day.overtimeHours() > 0 && day.workHalfDays() == 0) issues.add("OVERTIME_WITHOUT_WORK");
        if (day.onCall() && day.absenceHalfDays() == 2) issues.add("ON_CALL_DURING_FULL_ABSENCE");
        if ((isWeekend || isHoliday) && day.workHalfDays() > 0 && blank(day.exceptionReason()))
            issues.add("NON_WORKING_DAY_NEEDS_REASON");
        return issues;
    }

    /** Totaux et valorisation HT ; arrondi du demi-TJM au centime supérieur à 0,5 (Math.round de JS). */
    static Totals computeTotals(List<Day> days, Rates rates) {
        int work = 0, absence = 0, overtime = 0, onCall = 0;
        for (Day d : days) {
            work += d.workHalfDays();
            absence += d.absenceHalfDays();
            if (d.workHalfDays() > 0) overtime += d.overtimeHours();
            if (d.onCall() && d.absenceHalfDays() < 2) onCall += 1;
        }
        long halfDayValue = (long) work * rates.dailyRateCents();
        long amount = Math.floorDiv(halfDayValue + 1, 2) + (long) overtime * rates.overtimeHourlyRateCents()
                + (long) onCall * rates.onCallRateCents();
        return new Totals(work, absence, overtime, onCall, amount);
    }

    static final Rates ZERO = new Rates(0, 0, 0);

    /**
     * Contrôles bloquants et avertissements avant soumission ({@code checkSubmission}).
     * {@code hasSignature} null : non contrôlé (autosave).
     */
    static Check checkSubmission(List<Day> days, YearMonth month, Set<LocalDate> holidays, List<Period> periods,
                                 boolean mixedRates, Boolean hasSignature, long poRemainingHalfDays, LocalDate today) {
        List<Issue> errors = new ArrayList<>();
        List<Issue> warnings = new ArrayList<>();
        List<LocalDate> dates = BusinessCalendar.monthDates(month);
        LocalDate first = dates.getFirst();
        LocalDate last = dates.getLast();
        Set<LocalDate> seen = new HashSet<>();
        if (today.isBefore(first)) errors.add(Issue.of("FUTURE_MONTH"));
        else if (today.isBefore(last)) warnings.add(Issue.of("MONTH_NOT_OVER"));

        for (Day day : days) {
            if (!seen.add(day.date())) errors.add(Issue.at("DUPLICATE_DATE", day.date()));
            if (!dates.contains(day.date())) {
                errors.add(Issue.at("OUTSIDE_MONTH", day.date()));
                continue;
            }
            if (!inPeriod(day.date(), periods) && !isBlank(day)) errors.add(Issue.at("OUTSIDE_CONTRACT", day.date()));
            if (length(day.comment()) > MAX_COMMENT_LENGTH || length(day.exceptionReason()) > MAX_COMMENT_LENGTH)
                errors.add(Issue.at("COMMENT_TOO_LONG", day.date()));
            for (String code : validateDay(day, BusinessCalendar.isWeekend(day.date()), holidays.contains(day.date())))
                errors.add(Issue.at(code, day.date()));
        }
        Totals totals = computeTotals(days, ZERO);
        if (totals.workHalfDays() == 0) errors.add(Issue.of("EMPTY_TIMESHEET"));
        if (totals.workHalfDays() > poRemainingHalfDays) errors.add(Issue.of("PO_BUDGET_EXCEEDED"));
        if (mixedRates) errors.add(Issue.of("MIXED_RATES"));
        if (Boolean.FALSE.equals(hasSignature)) errors.add(Issue.of("SIGNATURE_MISSING"));

        Set<LocalDate> filled = new HashSet<>();
        for (Day d : days) if (d.workHalfDays() + d.absenceHalfDays() > 0) filled.add(d.date());
        List<LocalDate> unfilled = dates.stream().filter(d -> !BusinessCalendar.isWeekend(d) && !holidays.contains(d)
                && inPeriod(d, periods) && !d.isAfter(today) && !filled.contains(d)).toList();
        if (!unfilled.isEmpty()) warnings.add(new Issue("UNFILLED_WORKING_DAYS", unfilled.getFirst(), unfilled.size()));
        return new Check(errors, warnings);
    }

    private static int length(String s) {
        return s == null ? 0 : s.length();
    }

    private static String plural(int n, String word) {
        return n + " " + word + (n > 1 ? "s" : "");
    }

    /** Points d'attention pour le manager ({@code attentionPoints}). */
    static List<AttentionPoint> attentionPoints(YearMonth month, List<Day> days, Set<LocalDate> holidays,
                                                List<Period> periods, LocalDate submittedOn, long poConsumedOthers,
                                                long poBudget, Long previousAmountCents, long amountCents) {
        List<AttentionPoint> points = new ArrayList<>();
        Totals totals = computeTotals(days, ZERO);
        List<LocalDate> nonWorking = days.stream()
                .filter(d -> d.workHalfDays() > 0 && (BusinessCalendar.isWeekend(d.date()) || holidays.contains(d.date())))
                .map(Day::date).toList();
        if (!nonWorking.isEmpty()) {
            points.add(new AttentionPoint("warning", "NON_WORKING_DAYS_WORKED", plural(nonWorking.size(), "jour")
                    + " travaillé" + (nonWorking.size() > 1 ? "s" : "") + " un week-end ou un férié (motif saisi).", nonWorking));
        }
        if (totals.overtimeHours() > OVERTIME_HOURS_PER_MONTH) {
            points.add(new AttentionPoint("warning", "OVERTIME_HIGH", totals.overtimeHours() + " h sup. dans le mois (seuil "
                    + OVERTIME_HOURS_PER_MONTH + " h).", days.stream()
                    .filter(d -> d.overtimeHours() > 0 && d.workHalfDays() > 0).map(Day::date).toList()));
        }
        if (totals.onCall() > 0) {
            points.add(new AttentionPoint("info", "ON_CALL", plural(totals.onCall(), "astreinte") + " déclarée"
                    + (totals.onCall() > 1 ? "s" : "") + ".", days.stream()
                    .filter(d -> d.onCall() && d.absenceHalfDays() < 2).map(Day::date).toList()));
        }
        List<LocalDate> commented = days.stream().filter(d -> !blank(d.comment())).map(Day::date).toList();
        if (!commented.isEmpty()) {
            points.add(new AttentionPoint("info", "COMMENTS", plural(commented.size(), "commentaire") + " du freelance.", commented));
        }
        Set<LocalDate> filled = new LinkedHashSet<>();
        for (Day d : days) if (d.workHalfDays() + d.absenceHalfDays() > 0) filled.add(d.date());
        List<LocalDate> monthDays = BusinessCalendar.monthDates(month);
        LocalDate lastDay = monthDays.getLast();
        LocalDate horizon = submittedOn != null && submittedOn.isBefore(lastDay) ? submittedOn : lastDay;
        List<LocalDate> unfilled = monthDays.stream().filter(d -> !BusinessCalendar.isWeekend(d) && !holidays.contains(d)
                && inPeriod(d, periods) && !d.isAfter(horizon) && !filled.contains(d)).toList();
        if (submittedOn != null && submittedOn.isBefore(lastDay)) {
            points.add(new AttentionPoint("warning", "MONTH_NOT_OVER",
                    "CRA soumis avant la fin du mois : la validation verrouillera aussi les jours restants.", null));
        }
        if (!unfilled.isEmpty()) {
            points.add(new AttentionPoint("info", "UNFILLED_DAYS", plural(unfilled.size(), "jour ouvré") + " sans saisie (non travaillé"
                    + (unfilled.size() > 1 ? "s" : "") + ").", unfilled));
        }
        long after = poConsumedOthers + totals.workHalfDays();
        double ratio = poBudget > 0 ? (double) after / poBudget : 1;
        long pct = Math.round(ratio * 100);
        if (after > poBudget) {
            points.add(new AttentionPoint("warning", "PO_EXCEEDED", "Le bon de commande serait dépassé (" + pct + " % du budget).", null));
        } else if (ratio >= PO_TIGHT_RATIO) {
            points.add(new AttentionPoint("warning", "PO_TIGHT", "Bon de commande tendu : " + pct + " % consommé après validation.", null));
        } else {
            points.add(new AttentionPoint("ok", "PO_OK", "Contrôle PO OK : " + pct + " % consommé après validation.", null));
        }
        if (previousAmountCents != null && previousAmountCents > 0) {
            double variation = (double) (amountCents - previousAmountCents) / previousAmountCents;
            if (Math.abs(variation) > AMOUNT_VARIATION_RATIO) {
                points.add(new AttentionPoint("info", "AMOUNT_VARIATION", "Montant " + (variation > 0 ? "en hausse" : "en baisse")
                        + " de " + Math.round(Math.abs(variation) * 100) + " % par rapport au mois précédent.", null));
            }
        }
        return points;
    }

    static boolean isClean(List<AttentionPoint> points) {
        return points.stream().noneMatch(p -> "warning".equals(p.level()));
    }

    /** Empreinte comparable d'un ensemble de journées (rejeu d'une sauvegarde dont la réponse a été perdue). */
    static String fingerprint(List<Day> days) {
        return days.stream().sorted(Comparator.comparing(Day::date))
                .map(d -> d.date() + "|" + d.workHalfDays() + "|" + d.absenceHalfDays() + "|" + d.half() + "|"
                        + d.overtimeHours() + "|" + d.onCall() + "|" + d.comment() + "|" + d.exceptionReason())
                .reduce("", (a, b) -> a + "\n" + b);
    }
}
