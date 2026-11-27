package com.freelancehub.calendar.internal;

import com.freelancehub.calendar.Holiday;
import com.freelancehub.calendar.Holidays;
import com.freelancehub.shared.ApiException;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/calendar")
class CalendarController {

    private final Holidays holidays;

    CalendarController(Holidays holidays) {
        this.holidays = holidays;
    }

    /** Fériés d'un pays sur un mois (données publiques : aussi pour la page publique de vérification). */
    @GetMapping("/holidays")
    List<Holiday> holidays(@RequestParam String country, @RequestParam String month) {
        if (!country.matches("^[A-Z]{2}$")) throw new ApiException.Validation("Pays invalide.");
        try {
            return holidays.forMonth(country, YearMonth.parse(month));
        } catch (DateTimeParseException e) {
            throw new ApiException.Validation("Mois invalide (AAAA-MM).");
        }
    }
}
