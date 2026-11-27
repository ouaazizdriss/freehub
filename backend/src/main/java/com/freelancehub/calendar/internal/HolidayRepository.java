package com.freelancehub.calendar.internal;

import com.freelancehub.calendar.Holiday;
import com.freelancehub.calendar.Holidays;
import java.time.YearMonth;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class HolidayRepository implements Holidays {

    private final JdbcClient jdbc;

    HolidayRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Holiday> forMonth(String country, YearMonth month) {
        return jdbc.sql("""
                SELECT date, label, tentative FROM "Holiday"
                 WHERE country = :country AND date BETWEEN :first AND :last ORDER BY date
                """)
                .param("country", country).param("first", month.atDay(1)).param("last", month.atEndOfMonth())
                .query((rs, i) -> new Holiday(rs.getObject("date", java.time.LocalDate.class), rs.getString("label"),
                        rs.getBoolean("tentative")))
                .list();
    }
}
