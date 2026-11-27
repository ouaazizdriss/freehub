package com.freelancehub.reporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.freelancehub.reporting.internal.Alerts.Alert;
import com.freelancehub.reporting.internal.Dashboards.Dashboard;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Role;
import com.freelancehub.support.ApiTest;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * E7 : tableau de bord et alertes du pilotage (portage de {@code dashboard()} / {@code buildAlerts}), lus dans les
 * vues reporting_* : périmètre du manager, KPI, clôture, retards, alertes triées par gravité avec les libellés de
 * Next.js. Date du jour fixée (le 10 juin 2040 : période de clôture juin, échéance de mai dépassée).
 */
class ReportingIT extends ApiTest {

    static final LocalDate TODAY = LocalDate.of(2040, 6, 10);

    @Autowired Dashboards dashboards;

    private static CurrentUser viewer(String id, Role role) {
        return new CurrentUser(id, "Pilote", id + "@test.local", role, null);
    }

    record Scenario(String manager, String f1, String f2, String f1Name, String f2Name, String mission) {}

    /**
     * Mission « Pilotage » du manager pour l'année {@code y} (une année par test : l'Admin voit tout) : deux BC actifs
     * (et un terminé), deux freelances actifs, un désactivé.
     */
    private Scenario scenario(String suffix, int y) {
        String manager = userWith(Role.MANAGER, "Manager " + suffix);
        String mission = fx.mission("Pilotage " + suffix, manager, "MA", (y - 1) + "-10-01", y + "-12-31");
        fx.purchaseOrder(mission, "PO-OLD-" + suffix, 50, (y - 1) + "-10-01", y + "-03-31");
        String po1 = fx.purchaseOrder(mission, "PO-1-" + suffix, 100, y + "-01-01", y + "-12-31");
        String po2 = fx.purchaseOrder(mission, "PO-2-" + suffix, 10, y + "-02-01", y + "-12-31");
        String f1Name = "Alice " + suffix, f2Name = "Bruno " + suffix;
        String f1 = fx.freelancer(userWith(Role.FREELANCE, f1Name));
        String f2 = fx.freelancer(userWith(Role.FREELANCE, f2Name));
        String gone = userWith(Role.FREELANCE, "Chloé " + suffix);
        String f3 = fx.freelancer(gone);
        String c1 = fx.contract(f1, mission, 60000, y + "-01-01", y + "-06-15");
        String c2 = fx.contract(f2, mission, 60000, y + "-01-01", y + "-07-05");
        fx.contract(f3, mission, 60000, y + "-01-01", y + "-12-31");
        fx.deactivate(gone);
        // Mai : (Alice, BC1) validé 80, (Alice, BC2) soumis 12, (Bruno, BC1) validé 4, (Bruno, BC2) manquant → retard.
        fx.timesheet(f1, po1, c1, y + "-05-01", "VALIDATED", 80);
        fx.timesheet(f1, po2, c1, y + "-05-01", "SUBMITTED", 12);
        fx.timesheet(f2, po1, c2, y + "-05-01", "VALIDATED", 4);
        // Juin : (Alice, BC1) soumis 6 ; (Bruno, BC1) brouillon : à déposer comme les deux autres.
        fx.timesheet(f1, po1, c1, y + "-06-01", "SUBMITTED", 6);
        fx.timesheet(f2, po1, c2, y + "-06-01", "DRAFT", 2);
        // Pièces : Alice n'en a aucune (dossier incomplet) ; l'URSSAF de Bruno expire sous 30 jours.
        fx.document(f2, "URSSAF", y + "-06-20");
        fx.document(f2, "INSURANCE", (y + 1) + "-01-01");
        fx.document(f2, "KBIS", null);
        return new Scenario(manager, f1, f2, f1Name, f2Name, "Pilotage " + suffix);
    }

    @Test
    void manager_dashboard_matches_the_nextjs_computation() {
        Scenario s = scenario("A", 2040);
        scenario("B", 2040); // autre manager : hors périmètre
        Dashboard d = dashboards.dashboard(viewer(s.manager(), Role.MANAGER), TODAY);

        assertThat(d.period()).isEqualTo(new Dashboards.Period(2040, 6, LocalDate.of(2040, 7, 5), "Juin 2040"));
        assertThat(d.late()).isEqualTo(new Dashboards.Late("Mai 2040", LocalDate.of(2040, 6, 5), 1));
        assertThat(d.kpis()).isEqualTo(new Dashboards.Kpis(2, 1, 6, 110, 102, 1, 3));
        assertThat(d.closing()).isEqualTo(new Dashboards.Closing(4, 0, 1, 3));
        assertThat(d.missions()).extracting(Dashboards.MissionLine::po, Dashboards.MissionLine::consumedHalfDays,
                        Dashboards.MissionLine::level)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("PO-1-A", 90, "tight"),
                        org.assertj.core.groups.Tuple.tuple("PO-2-A", 12, "exceeded"));
        assertThat(d.alerts()).containsExactly(
                new Alert("danger", "PO_EXCEEDED", "PO-2-A dépassé", s.mission() + " : 120 % du budget consommé.", null),
                new Alert("danger", "CONTRACT_ENDING", "Fin de mission dans 5 j", s.f1Name() + " — " + s.mission() + ".",
                        "/freelances/" + s.f1()),
                new Alert("danger", "DOCS_EXPIRED", "1 dossier documentaire incomplet",
                        "Pièce manquante ou expirée : " + s.f1Name() + ".", "/freelances?filtre=DOCS_KO"),
                new Alert("danger", "CRA_LATE", "1 CRA en retard", "Mai 2040 non déposé : " + s.f2Name() + ".", null),
                new Alert("warning", "PO_TIGHT", "PO-1-A tendu", s.mission() + " : 90 % du budget consommé.", null),
                new Alert("warning", "CONTRACT_ENDING", "Fin de mission dans 25 j", s.f2Name() + " — " + s.mission() + ".",
                        "/freelances/" + s.f2()),
                new Alert("info", "DOCS_EXPIRING", "Pièces bientôt expirées", "À renouveler sous 30 j : " + s.f2Name() + ".",
                        null));
    }

    @Test
    void closing_window_has_no_late_list_and_admin_sees_every_mission() {
        Scenario a = scenario("C", 2041);
        Scenario b = scenario("D", 2041);
        // Le 3 juin : clôture de mai en cours (échéance le 5) ; pas encore de retard.
        Dashboard early = dashboards.dashboard(viewer(a.manager(), Role.MANAGER), LocalDate.of(2041, 6, 3));
        assertThat(early.period().label()).isEqualTo("Mai 2041");
        assertThat(early.late().count()).isZero();
        assertThat(early.closing()).isEqualTo(new Dashboards.Closing(4, 2, 1, 1));
        assertThat(early.alerts()).noneMatch(x -> x.kind().equals("CRA_LATE"));

        String admin = userWith(Role.ADMIN, "Inès");
        Dashboard all = dashboards.dashboard(viewer(admin, Role.ADMIN), LocalDate.of(2041, 6, 10));
        assertThat(all.missions()).extracting(Dashboards.MissionLine::po).contains("PO-1-C", "PO-2-C", "PO-1-D", "PO-2-D")
                .doesNotContain("PO-OLD-C");
        assertThat(all.alerts()).filteredOn(x -> x.kind().equals("CRA_LATE")).singleElement()
                .satisfies(x -> assertThat(x.detail()).isEqualTo("Mai 2041 non déposé : " + a.f2Name() + ", " + b.f2Name() + "."));
    }

    @Test
    void list_of_names_is_capped_at_three() {
        assertThat(Alerts.list(List.of("A", "B", "C"))).isEqualTo("A, B, C");
        assertThat(Alerts.list(List.of("A", "B", "C", "D", "E"))).isEqualTo("A, B, C et 2 autre(s)");
        assertThat(Dashboards.label(java.time.YearMonth.of(2026, 8))).isEqualTo("Août 2026");
    }

    @Test
    void endpoints_are_reserved_to_pilotage_profiles() throws Exception {
        Scenario s = scenario("E", 2042);
        mvc.perform(get("/api/reporting/dashboard")).andExpect(status().isUnauthorized());
        mvc.perform(as(userWith(Role.FREELANCE, "Nadia"), get("/api/reporting/dashboard"))).andExpect(status().isForbidden());
        mvc.perform(as(userWith(Role.FREELANCE, "Nadia"), get("/api/reporting/alerts"))).andExpect(status().isForbidden());
        mvc.perform(as(s.manager(), get("/api/reporting/dashboard"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.period.year").isNumber())
                .andExpect(jsonPath("$.period.deadline").isString())
                .andExpect(jsonPath("$.kpis.activeFreelancers").isNumber())
                .andExpect(jsonPath("$.closing.expected").isNumber())
                .andExpect(jsonPath("$.missions").isArray())
                .andExpect(jsonPath("$.alerts").isArray());
        mvc.perform(as(userWith(Role.FINANCE, "Youssef"), get("/api/reporting/alerts"))).andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }
}
