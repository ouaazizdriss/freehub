package com.freelancehub.absence.internal;

import com.freelancehub.calendar.BusinessCalendar;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Impact capacitaire (portage de {@code missionCapacity} et {@code absenceWorkingDays}, module pur). */
final class Capacity {

    private Capacity() {}

    record Range(LocalDate start, LocalDate end) {
        boolean contains(LocalDate d) {
            return !d.isBefore(start) && !d.isAfter(end);
        }
    }

    record Member(String freelancerId, String name, List<Range> periods, List<Range> absences) {}

    record Overlap(LocalDate date, List<String> names) {}

    record MissionCapacity(String id, String name, int capacityDays, int absentDays, double ratio, List<Overlap> overlaps) {}

    static List<LocalDate> absenceWorkingDays(Range range, YearMonth month, Set<LocalDate> holidays) {
        return BusinessCalendar.monthDates(month).stream()
                .filter(d -> range.contains(d) && !BusinessCalendar.isWeekend(d) && !holidays.contains(d)).toList();
    }

    static MissionCapacity of(String id, String name, YearMonth month, Set<LocalDate> holidays, List<Member> members) {
        List<LocalDate> working = BusinessCalendar.workingDays(month, holidays);
        Map<LocalDate, List<String>> absentByDay = new LinkedHashMap<>();
        int absentDays = 0;
        int capacityDays = 0;
        for (Member m : members) {
            capacityDays += (int) working.stream().filter(d -> m.periods().stream().anyMatch(p -> p.contains(d))).count();
            Set<LocalDate> days = new LinkedHashSet<>();
            for (Range r : m.absences()) {
                for (LocalDate d : absenceWorkingDays(r, month, holidays)) {
                    if (m.periods().stream().anyMatch(p -> p.contains(d))) days.add(d);
                }
            }
            absentDays += days.size();
            for (LocalDate d : days) absentByDay.computeIfAbsent(d, k -> new ArrayList<>()).add(m.name());
        }
        List<Overlap> overlaps = absentByDay.entrySet().stream().filter(e -> e.getValue().size() > 1)
                .sorted(Map.Entry.comparingByKey()).map(e -> new Overlap(e.getKey(), List.copyOf(e.getValue()))).toList();
        return new MissionCapacity(id, name, capacityDays, absentDays,
                capacityDays > 0 ? (double) absentDays / capacityDays : 0, overlaps);
    }
}
