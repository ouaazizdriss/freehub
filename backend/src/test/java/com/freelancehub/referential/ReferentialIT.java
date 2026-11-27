package com.freelancehub.referential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.freelancehub.shared.Role;
import com.freelancehub.support.ApiTest;
import com.freelancehub.support.TestTokens;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ReferentialIT extends ApiTest {

    @Autowired Referential referential;

    @Test
    void only_admin_writes_and_creation_is_audited_without_email() throws Exception {
        String admin = userWith(Role.ADMIN, "Inès");
        String manager = userWith(Role.MANAGER, "Mehdi");
        String body = """
                {"name":"Zoé Martin","email":"Zoe.Martin@Example.com","jobTitle":"Développeuse","company":"","siret":"12345678901234"}
                """;
        mvc.perform(json(manager, post("/api/referential/freelancers"), body)).andExpect(status().isForbidden());
        String id = com.jayway.jsonpath.JsonPath.read(mvc.perform(json(admin, post("/api/referential/freelancers"), body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.sql("SELECT u.email FROM \"Freelancer\" f JOIN \"User\" u ON u.id = f.\"userId\" WHERE f.id = :id")
                .param("id", id).query(String.class).single()).isEqualTo("zoe.martin@example.com");
        assertThat(fx.audits("Freelancer", id, "CREATE")).isEqualTo(1);
        assertThat(jdbc.sql("SELECT payload IS NULL FROM \"AuditLog\" WHERE \"entityId\" = :id").param("id", id)
                .query(Boolean.class).single()).isTrue();
        // Doublon d'e-mail : 409 avec le message du formulaire.
        mvc.perform(json(admin, post("/api/referential/freelancers"), body)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Un compte existe déjà avec cet e-mail."));
        // Entrée invalide : erreurs par champ.
        mvc.perform(json(admin, post("/api/referential/freelancers"), """
                {"name":"Z","email":"pas-un-email","jobTitle":"Dev","siret":"123"}
                """)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Vérifiez les champs signalés."))
                .andExpect(jsonPath("$.errors[?(@.pointer=='/siret')].message").value("SIRET : 14 chiffres"));
    }

    @Test
    void deactivation_revokes_sessions_immediately() throws Exception {
        String admin = userWith(Role.ADMIN, "Inès");
        String user = userWith(Role.FREELANCE, "Karim");
        String f = fx.freelancer(user);
        String token = TestTokens.dev(user, 0);
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mvc.perform(json(admin, patch("/api/referential/freelancers/" + f + "/active"), "{\"active\":false}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        assertThat(fx.audits("Freelancer", f, "DEACTIVATE")).isEqualTo(1);
    }

    @Test
    void manager_sees_only_freelancers_of_his_missions_and_404_otherwise() throws Exception {
        String m1 = userWith(Role.MANAGER, "Mehdi");
        String m2 = userWith(Role.MANAGER, "Salma");
        String mine = fx.freelancer(userWith(Role.FREELANCE, "Léa"));
        String other = fx.freelancer(userWith(Role.FREELANCE, "Yanis"));
        String mission = fx.mission("Refonte", m1, "MA", "2030-01-01", "2032-12-31");
        String mission2 = fx.mission("Autre", m2, "MA", "2030-01-01", "2032-12-31");
        fx.purchaseOrder(mission, "PO-R-1", 100, "2030-01-01", "2032-12-31");
        fx.contract(mine, mission, 60000, "2030-01-01", "2032-12-31");
        fx.contract(other, mission2, 60000, "2030-01-01", "2032-12-31");
        mvc.perform(as(m1, get("/api/referential/freelancers"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].id").value(mine))
                .andExpect(jsonPath("$[0].poNumber").value("PO-R-1"))
                .andExpect(jsonPath("$[0].documents.URSSAF").value("missing"))
                .andExpect(jsonPath("$[0].status").value("DOCS_KO"));
        mvc.perform(as(m1, get("/api/referential/freelancers/" + other))).andExpect(status().isNotFound());
        mvc.perform(as(m1, get("/api/referential/freelancers/" + mine))).andExpect(status().isOk())
                .andExpect(jsonPath("$.contracts.length()").value(1));
        String freelancer = userWith(Role.FREELANCE, "Nadia");
        mvc.perform(as(freelancer, get("/api/referential/freelancers"))).andExpect(status().isForbidden());
        // Finance : lecture de tout le portefeuille (pilotage), sans écriture.
        String finance = userWith(Role.FINANCE, "Youssef");
        mvc.perform(as(finance, get("/api/referential/missions"))).andExpect(status().isOk());
        mvc.perform(json(finance, post("/api/referential/missions"), "{}")).andExpect(status().isForbidden());
    }

    @Test
    void contract_rules_overlap_currency_and_frozen_rates() throws Exception {
        String admin = userWith(Role.ADMIN, "Inès");
        String manager = userWith(Role.MANAGER, "Mehdi");
        String f = fx.freelancer(userWith(Role.FREELANCE, "Sofia"));
        String mission = fx.mission("Achats", manager, "FR", "2030-01-01", "2030-12-31");
        String po = fx.purchaseOrder(mission, "PO-C-1", 200, "2030-01-01", "2030-12-31");
        String body = """
                {"freelancerId":"%s","missionId":"%s","dailyRateCents":65000,"overtimeRateCents":9000,"onCallRateCents":15000,
                 "currency":"%s","startDate":"2030-01-01","endDate":"2030-06-30"}
                """;
        mvc.perform(json(admin, post("/api/referential/contracts"), body.formatted(f, mission, "MAD")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("La devise du contrat doit être celle des bons de commande de la mission."));
        String id = com.jayway.jsonpath.JsonPath.read(mvc.perform(json(admin, post("/api/referential/contracts"),
                body.formatted(f, mission, "EUR"))).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString(), "$.id");
        mvc.perform(json(admin, post("/api/referential/contracts"), body.formatted(f, mission, "EUR")))
                .andExpect(status().isConflict());
        fx.submittedTimesheet(f, po, id, "2030-02-01", 38);
        mvc.perform(json(admin, patch("/api/referential/contracts/" + id),
                "{\"endDate\":\"2030-06-30\",\"dailyRateCents\":70000,\"overtimeRateCents\":9000,\"onCallRateCents\":15000}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Des CRA ont été soumis sur ce contrat : créez un nouveau contrat (avenant) pour changer les taux."));
        mvc.perform(json(admin, patch("/api/referential/contracts/" + id),
                "{\"endDate\":\"2030-01-15\",\"dailyRateCents\":65000,\"overtimeRateCents\":9000,\"onCallRateCents\":15000}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(admin, patch("/api/referential/contracts/" + id),
                "{\"endDate\":\"2030-09-30\",\"dailyRateCents\":65000,\"overtimeRateCents\":9000,\"onCallRateCents\":15000}"))
                .andExpect(status().isOk());
        assertThat(fx.audits("Contract", id, "UPDATE")).isEqualTo(1);
        // Consommation du BC visible dans les missions (vue reporting_po_consumption).
        mvc.perform(as(admin, get("/api/referential/missions"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id=='" + mission + "')].purchaseOrders[0].consumedHalfDays").value(38));
        // API du module : une imputation par BC sur le mois.
        assertThat(referential.assignmentsForMonth(f, YearMonth.of(2030, 3))).singleElement()
                .satisfies(a -> assertThat(a.poNumber()).isEqualTo("PO-C-1"));
    }

    @Test
    void purchase_order_must_fit_the_mission_and_be_unique() throws Exception {
        String admin = userWith(Role.ADMIN, "Inès");
        String mission = fx.mission("Data", userWith(Role.MANAGER, "Mehdi"), "MA", "2030-01-01", "2030-12-31");
        String body = "{\"missionId\":\"%s\",\"number\":\"po-d-1\",\"budgetDays\":%s,\"currency\":\"EUR\",\"startDate\":\"2030-01-01\",\"endDate\":\"%s\"}";
        mvc.perform(json(admin, post("/api/referential/purchase-orders"), body.formatted(mission, "10.25", "2030-06-30")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message").value("Par demi-journée"));
        mvc.perform(json(admin, post("/api/referential/purchase-orders"), body.formatted(mission, "10.5", "2031-06-30")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].message").value("Hors mission"));
        mvc.perform(json(admin, post("/api/referential/purchase-orders"), body.formatted(mission, "10.5", "2030-06-30")))
                .andExpect(status().isCreated());
        assertThat(jdbc.sql("SELECT \"budgetHalfDays\" FROM \"PurchaseOrder\" WHERE number = 'PO-D-1'").query(Integer.class)
                .single()).isEqualTo(21);
        mvc.perform(json(admin, post("/api/referential/purchase-orders"), body.formatted(mission, "10.5", "2030-06-30")))
                .andExpect(status().isConflict());
    }
}
