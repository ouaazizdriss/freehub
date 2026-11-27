package com.freelancehub.calendar;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** API du module calendar : jours fériés par pays (Maroc, France). */
public interface Holidays {

    List<Holiday> forMonth(String country, YearMonth month);

    default Set<LocalDate> datesForMonth(String country, YearMonth month) {
        return forMonth(country, month).stream().map(Holiday::date).collect(Collectors.toUnmodifiableSet());
    }
}
