package com.freelancehub.calendar;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.freelancehub.shared.Ids;
import com.freelancehub.shared.Role;
import com.freelancehub.support.ApiTest;
import org.junit.jupiter.api.Test;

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
}
