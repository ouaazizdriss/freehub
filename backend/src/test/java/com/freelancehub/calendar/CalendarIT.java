package com.freelancehub.calendar;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.assertj.core.api.Assertions.assertThat;

import com.freelancehub.shared.Ids;
import com.freelancehub.shared.Role;
import com.freelancehub.support.ApiTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class CalendarIT extends ApiTest {

    @Test
    void holidays_of_a_country_and_month() throws Exception {
        jdbc.sql("INSERT INTO \"Holiday\" (id, country, date, label, tentative) VALUES (:id, 'MA', DATE '2031-07-30', 'Fête du Trône', false)")
                .param("id", Ids.newId()).update();
        jdbc.sql("INSERT INTO \"Holiday\" (id, country, date, label, tentative) VALUES (:id, 'FR', DATE '2031-07-14', 'Fête nationale', false)")
                .param("id", Ids.newId()).update();
        String u = userWith(Role.FREELANCE, "Camille");
        mvc.perform(as(u, get("/api/calendar/holidays?country=MA&month=2031-07"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].date").value("2031-07-30"))
                .andExpect(jsonPath("$[0].tentative").value(false));
        mvc.perform(as(u, get("/api/calendar/holidays?country=MA&month=2031-13"))).andExpect(status().isBadRequest());
        // Données publiques : lisibles sans jeton (page publique de vérification).
        mvc.perform(get("/api/calendar/holidays?country=MA&month=2031-07")).andExpect(status().isOk());
    }

    /**
     * E8-SEC-13 : endpoint public ; un mois hors format (année signée ou à plus de 4 chiffres, que YearMonth.parse admet)
     * donnait une erreur SQL, un 500 et une trace avec la requête au journal. Désormais 400, sans erreur journalisée.
     */
    @Test
    void out_of_range_months_are_bad_requests_without_error_log(CapturedOutput output) throws Exception {
        for (String month : List.of("+999999999-12", "-0001-01", "99999-01", "+2031-07", "2031-7", "2031-00", "2031-13", "")) {
            mvc.perform(get("/api/calendar/holidays").param("country", "MA").param("month", month))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("/problems/validation"))
                    .andExpect(jsonPath("$.detail").value("Mois invalide (AAAA-MM)."));
        }
        assertThat(output.getAll()).doesNotContain("Erreur inattendue").doesNotContain("FROM \"Holiday\"");
    }
}
