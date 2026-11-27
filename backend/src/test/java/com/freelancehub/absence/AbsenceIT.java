package com.freelancehub.absence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.shared.Role;
import com.freelancehub.support.ApiTest;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class AbsenceIT extends ApiTest {

    private static String body(String kind, LocalDate start, LocalDate end) {
        return "{\"kind\":\"%s\",\"start\":\"%s\",\"end\":\"%s\",\"comment\":\"Congé famille\"}".formatted(kind, start, end);
    }

    @Test
    void declare_notify_managers_refuse_overlap_and_audit() throws Exception {
        LocalDate today = BusinessCalendar.today();
        String manager = userWith(Role.MANAGER, "Mehdi");
        String user = userWith(Role.FREELANCE, "Camille");
        String f = fx.freelancer(user);
        String mission = fx.mission("Refonte", manager, "MA", today.minusYears(1).toString(), today.plusYears(1).toString());
        fx.contract(f, mission, 60000, today.minusYears(1).toString(), today.plusYears(1).toString());

        String res = mvc.perform(json(user, post("/api/absences"), body("LEAVE", today.plusDays(10), today.plusDays(12))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.managers.length()").value(1))
                .andExpect(jsonPath("$.managers[0].name").value("Mehdi"))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(res, "$.id");
        assertThat(fx.audits("Absence", id, "DECLARE")).isEqualTo(1);
        // Écouteurs de notification coupés dans les tests (application.yml de test) : aucune publication enregistrée.
        assertThat(jdbc.sql("SELECT count(*) FROM event_publication").query(Integer.class).single()).isZero();

        mvc.perform(json(user, post("/api/absences"), body("SICK", today.plusDays(12), today.plusDays(14))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Une absence est déjà déclarée sur tout ou partie de ces dates."));
        mvc.perform(json(user, post("/api/absences"), body("LEAVE", today.minusDays(40), today.minusDays(39))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Déclaration rétroactive limitée à 31 jours."));
        mvc.perform(json(user, post("/api/absences"), body("LEAVE", today.plusDays(30), today.plusDays(200))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].message").value("120 jours maximum"));
        mvc.perform(json(manager, post("/api/absences"), body("LEAVE", today.plusDays(50), today.plusDays(51))))
                .andExpect(status().isForbidden());

        // Plan de charge : le manager voit l'absence sans commentaire.
        String month = today.plusDays(10).toString().substring(0, 7);
        mvc.perform(as(manager, get("/api/absences/board?month=" + month))).andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].name").value("Camille"))
                .andExpect(jsonPath("$.rows[0].absences[0].comment").doesNotExist());
        mvc.perform(as(user, get("/api/absences"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].comment").value("Congé famille"));

        // Annulation : un autre freelance ne la voit pas ; le titulaire l'annule avant son début.
        String other = userWith(Role.FREELANCE, "Yanis");
        fx.freelancer(other);
        mvc.perform(as(other, delete("/api/absences/" + id))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Absence introuvable."));
        mvc.perform(as(user, delete("/api/absences/" + id))).andExpect(status().isOk());
        assertThat(fx.audits("Absence", id, "CANCEL")).isEqualTo(1);
    }

    /** E8-SEC-13 : même contrôle strict du mois que le calendrier (400 plutôt qu'une erreur SQL). */
    @Test
    void board_refuses_out_of_range_months() throws Exception {
        String manager = userWith(Role.MANAGER, "Salma");
        for (String month : new String[] {"+999999999-12", "2031-13", "31-01"}) {
            mvc.perform(as(manager, get("/api/absences/board").param("month", month))).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Mois invalide (AAAA-MM)."));
        }
    }
}
