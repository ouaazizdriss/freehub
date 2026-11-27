package com.freelancehub.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.freelancehub.TestcontainersConfiguration;
import com.freelancehub.shared.Role;
import com.freelancehub.support.Fixtures;
import com.freelancehub.support.TestTokens;
import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Critères de sortie E1 (plan 2.6, § 5.2) : compte désactivé et jeton étranger refusés. E8a (ADR-0030), jetons locaux :
 * connexion de démo, séparation des jetons de service et d'utilisateur, révocation et événements de sécurité par le
 * canal service. Le chemin Entra (jetons signés par un tenant de test) : {@code ServiceChannelIT}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class IdentityIT {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired Accounts accounts;
    Fixtures fx;

    @BeforeEach
    void setUp() {
        fx = new Fixtures(jdbc);
    }

    @Test
    void me_returns_the_user_read_from_the_database() throws Exception {
        String id = fx.user("Camille Rey", Role.FREELANCE);
        String freelancer = fx.freelancer(id);
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + TestTokens.dev(id, 0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.role").value("FREELANCE"))
                .andExpect(jsonPath("$.freelancerId").value(freelancer));
    }

    @Test
    void no_token_or_foreign_token_is_rejected_as_problem_json() throws Exception {
        String id = fx.user("Mehdi Tazi", Role.MANAGER);
        mvc.perform(get("/api/identity/me")).andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value("/problems/unauthenticated"));
        String otherAudience = TestTokens.sign(TestTokens.SECRET, "freelance-hub-next-dev", "other-api", id, 0, Instant.now().plusSeconds(60));
        String otherIssuer = TestTokens.sign(TestTokens.SECRET, "someone-else", "freelance-hub-api", id, 0, Instant.now().plusSeconds(60));
        String otherKey = TestTokens.sign("another-secret-0123456789-abcdefghijkl", "freelance-hub-next-dev", "freelance-hub-api", id, 0, Instant.now().plusSeconds(60));
        String expired = TestTokens.sign(TestTokens.SECRET, "freelance-hub-next-dev", "freelance-hub-api", id, 0, Instant.now().minusSeconds(120));
        // E8-SEC-08 : sans expiration, un jeton local resterait valable indéfiniment ; refusé.
        String noExpiry = TestTokens.devWithoutExpiry(id, 0);
        for (String token : new String[] {otherAudience, otherIssuer, otherKey, expired, noExpiry}) {
            mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void deactivated_account_and_revoked_session_are_rejected_at_the_next_request() throws Exception {
        String id = fx.user("Léa Fontaine", Role.FREELANCE);
        String token = TestTokens.dev(id, 0);
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk());

        accounts.setActive(id, false);
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        accounts.setActive(id, true);
        // Réactivé, mais l'ancienne session reste révoquée (version incrémentée deux fois).
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + TestTokens.dev(id, fx.sessionVersion(id))))
                .andExpect(status().isOk());
    }

    @Test
    void logout_revokes_every_session_and_is_audited() throws Exception {
        String id = fx.user("Yanis Berger", Role.FREELANCE);
        String token = TestTokens.dev(id, 0);
        mvc.perform(post("/api/identity/logout").header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        assertThat(jdbc.sql("SELECT count(*) FROM \"AuditLog\" WHERE entity = 'Security' AND action = 'LOGOUT' AND \"actorId\" = :id")
                .param("id", id).query(Integer.class).single()).isEqualTo(1);
    }

    // ---------- E8a : canal service et connexion de démo (ADR-0030) ----------

    private MockHttpServletRequestBuilder service(MockHttpServletRequestBuilder req) {
        return req.header("Authorization", "Bearer " + TestTokens.devService());
    }

    private MockHttpServletRequestBuilder serviceJson(MockHttpServletRequestBuilder req, String body) {
        return service(req).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private int securityEvents(String action, String actorId) {
        return fx.securityPayloads(action, actorId).size();
    }

    @Test
    void dev_sign_in_returns_the_active_account_and_logs_one_login() throws Exception {
        String email = "camille.e8a." + System.nanoTime() + "@test.local";
        String id = fx.userWithEmail("Camille Rey", Role.FREELANCE, email);
        mvc.perform(serviceJson(post("/api/identity/sign-in/dev"), "{\"email\":\"" + email.toUpperCase() + "\"}")
                        .header("X-Client-IP", "198.51.100.40"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value("Camille Rey"))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.sessionVersion").value(0));
        assertThat(fx.securityPayloads("LOGIN", id)).containsExactly("{\"provider\": \"dev\"}");

        // Inconnu, inactif, mal formé : même 401, sans événement (comme authorize() de Next.js).
        fx.deactivate(id);
        for (String body : new String[] {"{\"email\":\"" + email + "\"}", "{\"email\":\"nobody." + System.nanoTime() + "@test.local\"}",
                "{\"email\":\"pas un e-mail\"}", "{}"}) {
            mvc.perform(serviceJson(post("/api/identity/sign-in/dev"), body).header("X-Client-IP", "198.51.100.40"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.type").value("/problems/unauthenticated"));
        }
        assertThat(securityEvents("LOGIN", id)).isEqualTo(1);
    }

    @Test
    void demo_accounts_are_listed_for_the_development_service_only() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        String admin = fx.userWithEmail("Aaron Démo " + suffix, Role.ADMIN, "aaron." + suffix + "@test.local");
        fx.userWithEmail("Zoé Freelance " + suffix, Role.FREELANCE, "zoe." + suffix + "@test.local");
        String gone = fx.userWithEmail("Partie " + suffix, Role.ADMIN, "partie." + suffix + "@test.local");
        fx.deactivate(gone);
        String body = mvc.perform(service(get("/api/identity/sign-in/dev"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> names = JsonPath.read(body, "$[*].name");
        List<String> roles = JsonPath.read(body, "$[*].role");
        // Actifs seulement, par rôle (ordre de l'énumération) puis par nom, comme la requête Prisma de la page.
        assertThat(names).contains("Aaron Démo " + suffix, "Zoé Freelance " + suffix).doesNotContain("Partie " + suffix);
        assertThat(names.indexOf("Zoé Freelance " + suffix)).isLessThan(names.indexOf("Aaron Démo " + suffix));
        assertThat(roles).isSortedAccordingTo(java.util.Comparator.comparing(Role::valueOf));
        assertThat(body).doesNotContain(admin).doesNotContain("sessionVersion");
        mvc.perform(get("/api/identity/sign-in/dev").header("Authorization", "Bearer " + TestTokens.dev(admin, 0)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/identity/sign-in/dev")).andExpect(status().isUnauthorized());
    }

    @Test
    void service_and_user_tokens_are_separated_both_ways() throws Exception {
        String user = fx.user("Inès Lahlou", Role.ADMIN);
        String userToken = TestTokens.dev(user, 0);
        // Jeton de service sur une API métier : 403 et ACCESS_DENIED sans acteur.
        int anonymousDenials = securityEvents("ACCESS_DENIED", null);
        mvc.perform(service(get("/api/identity/me"))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("/problems/forbidden"));
        mvc.perform(service(get("/api/referential/freelancers"))).andExpect(status().isForbidden());
        assertThat(securityEvents("ACCESS_DENIED", null)).isEqualTo(anonymousDenials + 2);
        // Jeton d'utilisateur (même Admin) sur le canal service : 403 et ACCESS_DENIED à son nom.
        mvc.perform(post("/api/internal/identity/users/" + user + "/revoke-sessions").header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/internal/security-events").header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"CRON_UNAUTHORIZED\",\"details\":{\"ip\":\"x\"}}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/identity/sign-in/dev").header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"x@test.local\"}"))
                .andExpect(status().isForbidden());
        assertThat(fx.securityPayloads("ACCESS_DENIED", user)).hasSize(3)
                .allMatch(p -> p.contains("\"role\": \"ADMIN\"") && p.contains("/api/"));
        assertThat(fx.sessionVersion(user)).isZero();
        // Jetons de service mal formés : refusés à l'authentification, jamais pris pour un utilisateur.
        for (String token : new String[] {TestTokens.devService(TestTokens.SECRET, user, true),
                TestTokens.devService(TestTokens.SECRET, TestTokens.SERVICE_SUBJECT, false),
                TestTokens.devService(TestTokens.SECRET, TestTokens.SERVICE_SUBJECT, "true"),
                TestTokens.devService("another-secret-0123456789-abcdefghijkl", TestTokens.SERVICE_SUBJECT, true)}) {
            mvc.perform(post("/api/internal/identity/users/" + user + "/revoke-sessions").header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized());
            mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        }
        // Le jeton d'utilisateur reste valable pour son API.
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + userToken)).andExpect(status().isOk());
    }

    @Test
    void service_channel_revokes_every_session_and_logs_logout_for_the_holder() throws Exception {
        String id = fx.user("Yanis Alaoui", Role.FREELANCE);
        String token = TestTokens.dev(id, 0);
        mvc.perform(service(post("/api/internal/identity/users/" + id + "/revoke-sessions"))).andExpect(status().isNoContent());
        assertThat(fx.sessionVersion(id)).isEqualTo(1);
        assertThat(fx.securityPayloads("LOGOUT", id)).containsExactly("{}");
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        mvc.perform(service(post("/api/internal/identity/users/unknown-user/revoke-sessions"))).andExpect(status().isNotFound());
        mvc.perform(service(post("/api/internal/identity/users/" + "x".repeat(65) + "/revoke-sessions"))).andExpect(status().isNotFound());
        mvc.perform(post("/api/internal/identity/users/" + id + "/revoke-sessions")).andExpect(status().isUnauthorized());
        assertThat(fx.sessionVersion(id)).isEqualTo(1);
    }

    @Test
    void forwarded_security_events_write_the_next_js_row() throws Exception {
        String user = fx.user("Salma Berrada", Role.MANAGER);
        mvc.perform(serviceJson(post("/api/internal/security-events"),
                        "{\"action\":\"ACCESS_DENIED\",\"actorId\":\"" + user + "\",\"details\":{\"role\":\"MANAGER\",\"allowed\":[\"ADMIN\"]}}"))
                .andExpect(status().isNoContent());
        assertThat(fx.securityPayloads("ACCESS_DENIED", user)).containsExactly("{\"role\": \"MANAGER\", \"allowed\": [\"ADMIN\"]}");
        String site = "cross-site-" + System.nanoTime();
        mvc.perform(serviceJson(post("/api/internal/security-events"),
                        "{\"action\":\"CROSS_SITE_REQUEST_BLOCKED\",\"actorId\":null,\"details\":{\"path\":null,\"site\":\"" + site + "\"}}"))
                .andExpect(status().isNoContent());
        assertThat(fx.securityPayloads("CROSS_SITE_REQUEST_BLOCKED", null)).contains("{\"path\": null, \"site\": \"" + site + "\"}");
        String masked = "c***@x" + System.nanoTime() + ".test";
        mvc.perform(serviceJson(post("/api/internal/security-events"),
                        "{\"action\":\"LOGIN_DENIED\",\"details\":{\"provider\":\"microsoft-entra-id\",\"email\":\"" + masked + "\"}}"))
                .andExpect(status().isNoContent());
        assertThat(fx.securityPayloads("LOGIN_DENIED", null)).anyMatch(p -> p.contains(masked));
        mvc.perform(serviceJson(post("/api/internal/security-events"), "{\"action\":\"LOGOUT_REVOCATION_FAILED\",\"actorId\":\"" + user + "\"}"))
                .andExpect(status().isNoContent());
        assertThat(fx.securityPayloads("LOGOUT_REVOCATION_FAILED", user)).containsExactly("{}");
        mvc.perform(serviceJson(post("/api/internal/security-events"), "{\"action\":\"CRON_UNAUTHORIZED\",\"details\":{\"ip\":\"203.0.113.5\"}}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void forwarded_security_events_are_a_closed_and_bounded_list() throws Exception {
        String user = fx.user("Nadia Bennani", Role.FINANCE);
        String longText = "a".repeat(257);
        List<String> refused = List.of(
                "{\"action\":\"LOGIN\",\"actorId\":\"" + user + "\"}",                       // émise par Spring seul
                "{\"action\":\"LOGOUT\",\"actorId\":\"" + user + "\"}",
                "{\"action\":\"SSO_LINK\",\"actorId\":\"" + user + "\"}",
                "{\"action\":\"access_denied\"}",
                "{\"details\":{}}",
                "{\"action\":\"ACCESS_DENIED\",\"details\":{\"secret\":\"x\"}}",               // clé hors liste
                "{\"action\":\"CRON_UNAUTHORIZED\",\"details\":{\"path\":\"/x\"}}",            // clé d'une autre action
                "{\"action\":\"ACCESS_DENIED\",\"details\":{\"path\":{\"nested\":true}}}",     // objet imbriqué
                "{\"action\":\"ACCESS_DENIED\",\"details\":{\"path\":42}}",                    // nombre
                "{\"action\":\"ACCESS_DENIED\",\"details\":{\"path\":\"" + longText + "\"}}",    // trop long
                "{\"action\":\"ACCESS_DENIED\",\"details\":{\"allowed\":[\"A\",\"B\",\"C\",\"D\",\"E\",\"F\",\"G\",\"H\",\"I\",\"J\",\"K\"]}}",
                "{\"action\":\"ACCESS_DENIED\",\"details\":{\"allowed\":[\"" + "b".repeat(65) + "\"]}}",
                "{\"action\":\"ACCESS_DENIED\",\"details\":{\"allowed\":[1]}}",
                "{\"action\":\"ACCESS_DENIED\",\"details\":{\"path\":\"a\\u0000b\"}}",       // refusé par jsonb
                "{\"action\":\"LOGIN_DENIED\",\"details\":{\"email\":\"camille.rey@example.com\"}}", // e-mail en clair
                "{\"action\":\"ACCESS_DENIED\",\"actorId\":\"a b\"}",
                "{\"action\":\"ACCESS_DENIED\",\"actorId\":\"" + "x".repeat(65) + "\"}",
                "{\"action\":\"ACCESS_DENIED\",\"actorId\":\"unknown-account\"}",            // compte inconnu (clé étrangère)
                "[]",
                "pas du json");
        for (String body : refused) {
            mvc.perform(serviceJson(post("/api/internal/security-events"), body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("/problems/validation"));
        }
        for (String action : new String[] {"LOGIN", "LOGOUT", "SSO_LINK", "ACCESS_DENIED"})
            assertThat(securityEvents(action, user)).as(action).isZero();
        assertThat(securityEvents("ACCESS_DENIED", "unknown-account")).isZero();
    }

    @Test
    void dev_sign_in_is_rate_limited_per_client_address() throws Exception {
        String ip = "198.51.100." + (100 + (int) (System.nanoTime() % 100));
        long windowMs = 300_000;
        Instant window = Instant.ofEpochMilli(System.currentTimeMillis() / windowMs * windowMs);
        jdbc.sql("INSERT INTO \"RateLimit\" (key, \"windowStart\", count) VALUES (:k, :w, 20) ON CONFLICT (key, \"windowStart\") DO UPDATE SET count = 20")
                .param("k", "login:" + ip).param("w", Timestamp.from(window)).update();
        String email = "limited." + System.nanoTime() + "@test.local";
        String id = fx.userWithEmail("Limitée", Role.FREELANCE, email);
        mvc.perform(serviceJson(post("/api/identity/sign-in/dev"), "{\"email\":\"" + email + "\"}").header("X-Client-IP", ip))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.type").value("/problems/rate-limited"));
        assertThat(securityEvents("LOGIN", id)).isZero();
        mvc.perform(serviceJson(post("/api/identity/sign-in/dev"), "{\"email\":\"" + email + "\"}").header("X-Client-IP", ip + "1"))
                .andExpect(status().isOk());
    }

    @Test
    void unknown_routes_are_closed() throws Exception {
        mvc.perform(get("/internal/anything")).andExpect(status().isUnauthorized());
    }
}
