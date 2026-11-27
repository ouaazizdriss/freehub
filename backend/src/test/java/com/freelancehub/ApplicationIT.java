package com.freelancehub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** Démarrage complet sur une base vierge : les 11 migrations historiques + le registre d'événements. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ApplicationIT {

    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;

    @Test
    void flyway_replays_the_prisma_history_on_an_empty_database() {
        assertThat(jdbc.sql("SELECT max(version::int) FROM flyway_schema_history WHERE success").query(Integer.class).single())
                .isGreaterThanOrEqualTo(13);
        assertThat(jdbc.sql("SELECT count(*) FROM pg_trigger WHERE tgname IN ('TimesheetDay_lock', 'Timesheet_lock_validated') AND NOT tgisinternal")
                .query(Integer.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT to_regclass('public.event_publication') IS NOT NULL").query(Boolean.class).single()).isTrue();
    }

    @Test
    void health_is_public_and_everything_else_is_closed() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("default-src 'none'")));
        mvc.perform(get("/api/timesheets")).andExpect(status().isUnauthorized());
        mvc.perform(get("/elsewhere")).andExpect(status().isUnauthorized());
    }
}
