package com.freelancehub.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.freelancehub.TestcontainersConfiguration;
import com.freelancehub.identity.IdentityEvents.AccountLinked;
import com.freelancehub.shared.Role;
import com.freelancehub.support.EntraTestKeys;
import com.freelancehub.support.Fixtures;
import com.freelancehub.support.TestTokens;
import com.nimbusds.jwt.JWTClaimsSet;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * E8a (ADR-0030), configuration de production : Entra seul (tenant de test, clés publiées par un JWKS local), jetons de
 * développement désactivés. Connexion Entra par Spring (reconnaissance par oid, première liaison par e-mail, refus),
 * API métier réservée aux jetons demandés par l'application web (E8b) et canal service par jeton d'application Entra.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@RecordApplicationEvents
@TestPropertySource(properties = {
        "freelancehub.auth.dev-token-secret=",
        "freelancehub.auth.entra.tenant-id=" + EntraTestKeys.TENANT,
        "freelancehub.auth.entra.audience=" + EntraTestKeys.API,
        "freelancehub.auth.entra.web-client-id=" + EntraTestKeys.WEB_CLIENT})
class ServiceChannelIT {

    static final String SIGN_IN = "/api/identity/sign-in/entra";

    @DynamicPropertySource
    static void entraKeys(DynamicPropertyRegistry registry) {
        registry.add("freelancehub.auth.entra.jwk-set-uri", EntraTestKeys::jwksUri);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ApplicationEvents events;
    Fixtures fx;

    @BeforeEach
    void setUp() {
        fx = new Fixtures(jdbc);
    }

    // ---------- Outils ----------

    /** Domaine unique : l'e-mail masqué d'un LOGIN_DENIED (première lettre et domaine) reste propre au cas. */
    private static String unique(String prefix) {
        return prefix + "@d" + System.nanoTime() + ".entra.test";
    }

    /** Adresse propre à chaque appel : la limite « login » (20 / 5 min) ne gêne pas les autres cas. */
    private static String ip() {
        return "203.0.113." + (System.nanoTime() % 250) + "-" + System.nanoTime();
    }

    private ResultActions signIn(String accessToken, String idToken) throws Exception {
        return signIn(accessToken, idToken, ip());
    }

    private ResultActions signIn(String accessToken, String idToken, String clientIp) throws Exception {
        MockHttpServletRequestBuilder req = post(SIGN_IN).header("X-Client-IP", clientIp).contentType(MediaType.APPLICATION_JSON)
                .content(idToken == null ? "{}" : "{\"idToken\":\"" + idToken + "\"}");
        if (accessToken != null) req.header("Authorization", "Bearer " + accessToken);
        return mvc.perform(req);
    }

    private static String access(String oid) {
        return EntraTestKeys.sign(EntraTestKeys.accessToken(oid));
    }

    private static String id(String oid, String email) {
        return EntraTestKeys.sign(EntraTestKeys.idToken(oid, email));
    }

    private int denials(String email) {
        String masked = email.charAt(0) + "***@" + email.substring(email.indexOf('@') + 1);
        return (int) fx.securityPayloads("LOGIN_DENIED", null).stream().filter(p -> p.contains(masked)).count();
    }

    private long linkedEvents(String userId) {
        return events.stream(AccountLinked.class).filter(e -> e.userId().equals(userId)).count();
    }

    // ---------- Connexion Entra ----------

    @Test
    void known_identity_signs_in_by_oid_and_logs_one_login() throws Exception {
        String oid = EntraTestKeys.newOid();
        String user = fx.userWithEmail("Camille Rey", Role.FREELANCE, unique("camille"));
        fx.linkEntra(user, oid);
        signIn(access(oid), id(oid, "autre.adresse@entra.test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user))
                .andExpect(jsonPath("$.sessionVersion").value(0))
                .andExpect(jsonPath("$.notice").doesNotExist());
        assertThat(fx.securityPayloads("LOGIN", user)).containsExactly("{\"provider\": \"microsoft-entra-id\"}");
        assertThat(fx.securityPayloads("SSO_LINK", user)).isEmpty();
        assertThat(linkedEvents(user)).isZero();
    }

    @Test
    void first_sign_in_links_by_email_once_and_returns_the_notice() throws Exception {
        String oid = EntraTestKeys.newOid();
        String email = unique("mehdi");
        String user = fx.userWithEmail("Mehdi Tazi", Role.MANAGER, email);
        // Claim email en casse et espaces quelconques : comparé en minuscules, sans espaces (comme Next.js).
        signIn(access(oid), id(oid, "  " + email.toUpperCase() + " "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user))
                .andExpect(jsonPath("$.notice.to").value(email))
                .andExpect(jsonPath("$.notice.name").value("Mehdi Tazi"));
        assertThat(fx.entraOid(user)).isEqualTo(oid);
        assertThat(fx.securityPayloads("SSO_LINK", user)).containsExactly("{}");
        assertThat(linkedEvents(user)).isEqualTo(1);

        // Connexion suivante : reconnue par l'oid, sans nouvelle liaison ni e-mail.
        signIn(access(oid), id(oid, email)).andExpect(status().isOk()).andExpect(jsonPath("$.notice").doesNotExist());
        assertThat(fx.securityPayloads("SSO_LINK", user)).hasSize(1);
        assertThat(fx.securityPayloads("LOGIN", user)).hasSize(2);
        assertThat(linkedEvents(user)).isEqualTo(1);
    }

    @Test
    void link_is_refused_when_the_account_already_belongs_to_another_identity() throws Exception {
        String email = unique("ines");
        String user = fx.userWithEmail("Inès Lahlou", Role.ADMIN, email);
        String first = EntraTestKeys.newOid();
        fx.linkEntra(user, first);
        String intruder = EntraTestKeys.newOid();
        long accessDenied = fx.securityPayloads("ACCESS_DENIED", null).stream().filter(p -> p.contains(SIGN_IN)).count();
        signIn(access(intruder), id(intruder, email))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("/problems/sign-in-denied"));
        assertThat(fx.entraOid(user)).isEqualTo(first);
        assertThat(denials(email)).isEqualTo(1);
        assertThat(fx.securityPayloads("LOGIN_DENIED", null))
                .anyMatch(p -> p.equals("{\"email\": \"i***" + email.substring(email.indexOf('@')) + "\", \"provider\": \"microsoft-entra-id\"}"));
        assertThat(fx.securityPayloads("LOGIN", user)).isEmpty();
        // Ni ACCESS_DENIED en plus : un refus de connexion n'est journalisé qu'une fois.
        assertThat(fx.securityPayloads("ACCESS_DENIED", null).stream().filter(p -> p.contains(SIGN_IN)).count()).isEqualTo(accessDenied);
    }

    @Test
    void inactive_accounts_are_refused_by_oid_and_never_linked() throws Exception {
        String linkedEmail = unique("lea");
        String linked = fx.userWithEmail("Léa Fontaine", Role.FREELANCE, linkedEmail);
        String oid = EntraTestKeys.newOid();
        fx.linkEntra(linked, oid);
        fx.deactivate(linked);
        signIn(access(oid), id(oid, linkedEmail)).andExpect(status().isForbidden());

        String freeEmail = unique("yanis");
        String free = fx.userWithEmail("Yanis Berger", Role.FREELANCE, freeEmail);
        fx.deactivate(free);
        String other = EntraTestKeys.newOid();
        signIn(access(other), id(other, freeEmail)).andExpect(status().isForbidden());
        assertThat(fx.entraOid(free)).isNull();
        assertThat(denials(linkedEmail) + denials(freeEmail)).isEqualTo(2);
        assertThat(fx.securityPayloads("LOGIN", linked)).isEmpty();
    }

    @Test
    void unknown_email_missing_email_and_b2b_guests_are_refused() throws Exception {
        String oid = EntraTestKeys.newOid();
        String unknown = unique("inconnu");
        signIn(access(oid), id(oid, unknown)).andExpect(status().isForbidden());
        signIn(access(oid), id(oid, null)).andExpect(status().isForbidden());
        assertThat(denials(unknown)).isEqualTo(1);

        // Invité B2B / identité fédérée (claim idp), même sur un compte existant et libre.
        String email = unique("guest");
        String user = fx.userWithEmail("Invitée", Role.FINANCE, email);
        String guest = EntraTestKeys.newOid();
        signIn(access(guest), EntraTestKeys.sign(EntraTestKeys.idToken(guest, email).claim("idp", "https://sts.windows.net/x/")))
                .andExpect(status().isForbidden());
        signIn(EntraTestKeys.sign(EntraTestKeys.accessToken(guest).claim("idp", "live.com")), id(guest, email))
                .andExpect(status().isForbidden());
        assertThat(fx.entraOid(user)).isNull();
        assertThat(denials(email)).isEqualTo(2);
    }

    @Test
    void identity_token_must_be_valid_and_for_the_same_person() throws Exception {
        String email = unique("salma");
        String user = fx.userWithEmail("Salma Berrada", Role.MANAGER, email);
        String oid = EntraTestKeys.newOid();
        String otherOid = EntraTestKeys.newOid();
        List<String> refused = List.of(
                id(otherOid, email),                                                                   // oid différent
                EntraTestKeys.sign(EntraTestKeys.idToken(oid, email).audience(EntraTestKeys.API)),     // pas pour l'application web
                EntraTestKeys.sign(EntraTestKeys.idToken(oid, email).audience("autre-application")),
                EntraTestKeys.sign(EntraTestKeys.idToken(oid, email).claim("tid", EntraTestKeys.OTHER_TENANT)
                        .issuer(EntraTestKeys.issuer(EntraTestKeys.OTHER_TENANT))),                    // autre tenant
                EntraTestKeys.sign(EntraTestKeys.idToken(oid, email).claim("tid", EntraTestKeys.OTHER_TENANT)),
                EntraTestKeys.sign(EntraTestKeys.idToken(oid, email).expirationTime(Date.from(Instant.now().minusSeconds(300)))),
                EntraTestKeys.forge(EntraTestKeys.idToken(oid, email)),                                // signature
                "pas-un-jeton");
        for (String idToken : refused) {
            signIn(access(oid), idToken).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.type").value("/problems/sign-in-denied"));
        }
        signIn(access(oid), null).andExpect(status().isForbidden());
        assertThat(fx.entraOid(user)).isNull();
        assertThat(fx.securityPayloads("LOGIN", user)).isEmpty();
        // Puis la vraie paire : liée.
        signIn(access(oid), id(oid, email)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(user));
    }

    @Test
    void access_token_must_be_a_delegated_token_of_the_web_app_for_this_api() throws Exception {
        String email = unique("nadia");
        String user = fx.userWithEmail("Nadia Bennani", Role.FINANCE, email);
        String oid = EntraTestKeys.newOid();
        String idToken = id(oid, email);
        JWTClaimsSet.Builder otherTenant = EntraTestKeys.accessToken(oid).claim("tid", EntraTestKeys.OTHER_TENANT)
                .issuer(EntraTestKeys.issuer(EntraTestKeys.OTHER_TENANT));
        List<String> refused = List.of(
                EntraTestKeys.sign(otherTenant),                                                       // autre tenant
                EntraTestKeys.sign(EntraTestKeys.accessToken(oid).audience("api://autre-api")),        // autre audience
                EntraTestKeys.sign(EntraTestKeys.accessToken(oid).claim("azp", "autre-application")),  // autre appelant
                EntraTestKeys.sign(EntraTestKeys.accessToken(oid).claim("scp", null)),                 // pas délégué
                EntraTestKeys.sign(EntraTestKeys.serviceToken()),                                      // jeton d'application
                EntraTestKeys.sign(EntraTestKeys.accessToken(oid).expirationTime(Date.from(Instant.now().minusSeconds(300)))),
                EntraTestKeys.forge(EntraTestKeys.accessToken(oid)),                                   // signature
                TestTokens.dev(user, 0));                                                              // jeton local
        for (String token : refused) {
            signIn(token, idToken).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.type").value("/problems/unauthenticated"));
        }
        signIn(null, idToken).andExpect(status().isUnauthorized());
        // 401 : jeton refusé par la chaîne de connexion, rien n'est journalisé par Spring (Next.js journalise LOGIN_DENIED).
        assertThat(denials(email)).isZero();
        assertThat(fx.entraOid(user)).isNull();
        mvc.perform(get(SIGN_IN).header("Authorization", "Bearer " + access(oid))).andExpect(status().isForbidden());
    }

    @Test
    void entra_sign_in_is_rate_limited_per_client_address() throws Exception {
        String ip = "198.51.100.77-" + System.nanoTime();
        long windowMs = 300_000;
        Instant window = Instant.ofEpochMilli(System.currentTimeMillis() / windowMs * windowMs);
        jdbc.sql("INSERT INTO \"RateLimit\" (key, \"windowStart\", count) VALUES (:k, :w, 20) ON CONFLICT (key, \"windowStart\") DO UPDATE SET count = 20")
                .param("k", "login:" + ip).param("w", Timestamp.from(window)).update();
        String email = unique("rate");
        String user = fx.userWithEmail("Limitée", Role.FREELANCE, email);
        String oid = EntraTestKeys.newOid();
        signIn(access(oid), id(oid, email), ip).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.type").value("/problems/rate-limited"));
        assertThat(fx.entraOid(user)).isNull();
        signIn(access(oid), id(oid, email)).andExpect(status().isOk());
    }

    // ---------- API métier : jeton délégué demandé par l'application web ----------

    @Test
    void business_api_accepts_only_user_tokens_requested_by_the_web_app() throws Exception {
        String oid = EntraTestKeys.newOid();
        String user = fx.user("Rania Idrissi", Role.MANAGER);
        fx.linkEntra(user, oid);
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + access(oid)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(user));
        List<String> refused = List.of(
                EntraTestKeys.sign(EntraTestKeys.accessToken(oid).claim("azp", "autre-application")),     // autre client du tenant
                EntraTestKeys.sign(EntraTestKeys.accessToken(oid).claim("azp", null)),                    // ni azp ni appid
                EntraTestKeys.sign(EntraTestKeys.accessToken(oid).claim("azp", null).claim("appid", "autre-application")));
        for (String token : refused) {
            mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.type").value("/problems/unauthenticated"));
        }
        // Jeton v1 (appid au lieu d'azp) de l'application web : admis.
        mvc.perform(get("/api/identity/me").header("Authorization",
                        "Bearer " + EntraTestKeys.sign(EntraTestKeys.accessToken(oid).claim("azp", null).claim("appid", EntraTestKeys.WEB_CLIENT))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user));
        assertThat(fx.sessionVersion(user)).isZero();
    }

    // ---------- Canal service : jeton d'application Entra ----------

    @Test
    void entra_application_token_opens_the_service_channel_only() throws Exception {
        String user = fx.user("Hugo Martin", Role.FREELANCE);
        String service = EntraTestKeys.sign(EntraTestKeys.serviceToken());
        mvc.perform(post("/api/internal/identity/users/" + user + "/revoke-sessions").header("Authorization", "Bearer " + service))
                .andExpect(status().isNoContent());
        assertThat(fx.sessionVersion(user)).isEqualTo(1);
        assertThat(fx.securityPayloads("LOGOUT", user)).containsExactly("{}");
        mvc.perform(post("/api/internal/security-events").header("Authorization", "Bearer " + service)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"CRON_UNAUTHORIZED\",\"details\":{\"ip\":\"203.0.113.9\"}}"))
                .andExpect(status().isNoContent());
        // Ni API métier, ni connexion de démo (réservée au jeton local, désactivé ici).
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + service)).andExpect(status().isForbidden());
        mvc.perform(post("/api/identity/sign-in/dev").header("Authorization", "Bearer " + service)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"x@test.local\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/identity/sign-in/dev").header("Authorization", "Bearer " + service)).andExpect(status().isForbidden());
    }

    @Test
    void application_tokens_without_the_role_or_from_another_client_are_refused() throws Exception {
        String user = fx.user("Paul Durand", Role.FREELANCE);
        List<String> refused = List.of(
                EntraTestKeys.sign(EntraTestKeys.serviceToken().claim("roles", List.of("Autre.Role"))),
                EntraTestKeys.sign(EntraTestKeys.serviceToken().claim("roles", null)),
                EntraTestKeys.sign(EntraTestKeys.serviceToken().claim("azp", "autre-application")),
                EntraTestKeys.sign(EntraTestKeys.serviceToken().claim("azp", null).claim("appid", "autre-application")),
                EntraTestKeys.sign(EntraTestKeys.serviceToken().claim("idtyp", "user")),
                EntraTestKeys.sign(EntraTestKeys.serviceToken().audience("api://autre-api")),
                EntraTestKeys.forge(EntraTestKeys.serviceToken()));
        for (String token : refused) {
            mvc.perform(post("/api/internal/identity/users/" + user + "/revoke-sessions").header("Authorization", "Bearer " + token))
                    .andExpect(status().isUnauthorized());
        }
        // Jeton v1 (appid au lieu d'azp) de l'application web : admis.
        mvc.perform(post("/api/internal/identity/users/" + user + "/revoke-sessions").header("Authorization",
                        "Bearer " + EntraTestKeys.sign(EntraTestKeys.serviceToken().claim("azp", null).claim("appid", EntraTestKeys.WEB_CLIENT))))
                .andExpect(status().isNoContent());
        assertThat(fx.sessionVersion(user)).isEqualTo(1);
    }

    @Test
    void user_tokens_never_open_the_service_channel_and_dev_tokens_are_off() throws Exception {
        String oid = EntraTestKeys.newOid();
        String user = fx.user("Ana Costa", Role.ADMIN);
        fx.linkEntra(user, oid);
        String userToken = access(oid);
        mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + userToken)).andExpect(status().isOk());
        mvc.perform(post("/api/internal/identity/users/" + user + "/revoke-sessions").header("Authorization", "Bearer " + userToken))
                .andExpect(status().isForbidden());
        assertThat(fx.securityPayloads("ACCESS_DENIED", user)).hasSize(1).allMatch(p -> p.contains("/api/internal/"));
        assertThat(fx.sessionVersion(user)).isZero();
        // Même un rôle d'application porté par un jeton délégué ne fait pas un jeton de service.
        String delegatedWithRole = EntraTestKeys.sign(EntraTestKeys.accessToken(oid).claim("roles", List.of(EntraTestKeys.SERVICE_ROLE)));
        mvc.perform(post("/api/internal/identity/users/" + user + "/revoke-sessions").header("Authorization", "Bearer " + delegatedWithRole))
                .andExpect(status().isForbidden());
        // Jetons locaux désactivés : ni connexion de démo, ni canal service par jeton local.
        mvc.perform(post("/api/identity/sign-in/dev").header("Authorization", "Bearer " + TestTokens.devService())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"x@test.local\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/internal/identity/users/" + user + "/revoke-sessions").header("Authorization", "Bearer " + TestTokens.devService()))
                .andExpect(status().isUnauthorized());
        assertThat(fx.sessionVersion(user)).isZero();
    }

    // ---------- E8-SEC-02 : révocation des sessions appliquée par Spring aux jetons Entra ----------

    /** Jeton d'accès délégué émis à une date donnée (iat = nbf), valable une heure après. */
    private static String accessIssuedAt(String oid, Instant issuedAt) {
        return EntraTestKeys.sign(EntraTestKeys.accessToken(oid).issueTime(Date.from(issuedAt)).notBeforeTime(Date.from(issuedAt))
                .expirationTime(Date.from(issuedAt.plus(Duration.ofHours(1)))));
    }

    private ResultActions me(String token) throws Exception {
        return mvc.perform(get("/api/identity/me").header("Authorization", "Bearer " + token));
    }

    @Test
    void logout_refuses_copies_of_the_entra_access_token() throws Exception {
        String oid = EntraTestKeys.newOid();
        String user = fx.user("Karim Benali", Role.FREELANCE);
        fx.freelancer(user);
        fx.linkEntra(user, oid);
        String token = accessIssuedAt(oid, Instant.now().minusSeconds(60));
        me(token).andExpect(status().isOk());
        mvc.perform(post("/api/identity/logout").header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());
        // Le même jeton (copie) n'ouvre plus l'API : refusé par Spring lui-même, plus seulement par la DAL de Next.js.
        me(token).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/gdpr/export").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        assertThat(fx.sessionVersion(user)).isEqualTo(1);
        assertThat(jdbc.sql("SELECT \"sessionsRevokedAt\" IS NOT NULL FROM \"User\" WHERE id = :id").param("id", user)
                .query(Boolean.class).single()).isTrue();
    }

    @Test
    void a_new_sign_in_after_logout_works_and_tokens_from_before_stay_refused() throws Exception {
        String email = unique("karim");
        String user = fx.userWithEmail("Karim Benali", Role.FREELANCE, email);
        String oid = EntraTestKeys.newOid();
        fx.linkEntra(user, oid);
        Instant now = Instant.now();
        String before = accessIssuedAt(oid, now.minus(Duration.ofMinutes(6)));
        mvc.perform(post("/api/identity/logout").header("Authorization", "Bearer " + before)).andExpect(status().isNoContent());
        // Reconnexion juste après : l'iat du nouveau jeton peut précéder la révocation (horloge d'Entra, iat antidaté ;
        // ici 4 minutes). Admis à la connexion, qui ramène la borne à cet iat : la nouvelle session ouvre l'API.
        String renewed = accessIssuedAt(oid, now.minus(Duration.ofMinutes(4)));
        signIn(renewed, id(oid, email)).andExpect(status().isOk()).andExpect(jsonPath("$.sessionVersion").value(1));
        me(renewed).andExpect(status().isOk());
        // Jeton émis avant la déconnexion : toujours refusé (son iat précède celui du nouveau jeton).
        me(before).andExpect(status().isUnauthorized());
    }

    @Test
    void sign_in_with_an_access_token_issued_well_before_the_revocation_is_refused() throws Exception {
        String email = unique("lina");
        String user = fx.userWithEmail("Lina Haddad", Role.MANAGER, email);
        String oid = EntraTestKeys.newOid();
        fx.linkEntra(user, oid);
        String stale = accessIssuedAt(oid, Instant.now().minus(Duration.ofMinutes(20)));
        String service = EntraTestKeys.sign(EntraTestKeys.serviceToken());
        mvc.perform(post("/api/internal/identity/users/" + user + "/revoke-sessions").header("Authorization", "Bearer " + service))
                .andExpect(status().isNoContent());
        // Plus de 5 minutes avant la révocation : pas une question d'horloge, un jeton d'avant la révocation.
        signIn(stale, id(oid, email)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("/problems/sign-in-denied"));
        assertThat(denials(email)).isEqualTo(1);
        assertThat(fx.securityPayloads("LOGIN", user)).isEmpty();
        me(stale).andExpect(status().isUnauthorized());
        // Un jeton émis après la révocation ouvre la connexion et l'API.
        String fresh = accessIssuedAt(oid, Instant.now());
        signIn(fresh, id(oid, email)).andExpect(status().isOk());
        me(fresh).andExpect(status().isOk());
    }

    @Test
    void deactivation_then_reactivation_keeps_older_entra_tokens_refused() throws Exception {
        String adminOid = EntraTestKeys.newOid();
        String admin = fx.user("Inès Lahlou", Role.ADMIN);
        fx.linkEntra(admin, adminOid);
        String adminToken = accessIssuedAt(adminOid, Instant.now().minusSeconds(30));
        String oid = EntraTestKeys.newOid();
        String user = fx.user("Hugo Martin", Role.FREELANCE);
        String freelancer = fx.freelancer(user);
        fx.linkEntra(user, oid);
        String token = accessIssuedAt(oid, Instant.now().minusSeconds(60));
        me(token).andExpect(status().isOk());
        for (boolean active : new boolean[] {false, true}) {
            mvc.perform(patch("/api/referential/freelancers/" + freelancer + "/active").header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"active\":" + active + "}"))
                    .andExpect(status().isOk());
        }
        // Compte réactivé : le jeton d'avant la désactivation reste refusé (avant E8-SEC-02, il redevenait valable).
        me(token).andExpect(status().isUnauthorized());
        me(adminToken).andExpect(status().isOk());
    }

    // ---------- E8-SEC-08 : exp et iat exigés des jetons d'accès Entra ----------

    @Test
    void entra_access_tokens_without_expiry_or_issue_time_are_refused() throws Exception {
        String oid = EntraTestKeys.newOid();
        String user = fx.user("Nora Alami", Role.FINANCE);
        fx.linkEntra(user, oid);
        me(access(oid)).andExpect(status().isOk());
        me(EntraTestKeys.sign(EntraTestKeys.accessToken(oid).expirationTime(null))).andExpect(status().isUnauthorized());
        me(EntraTestKeys.sign(EntraTestKeys.accessToken(oid).issueTime(null))).andExpect(status().isUnauthorized());
        String email = unique("nora");
        String other = EntraTestKeys.newOid();
        fx.userWithEmail("Nora Bis", Role.FINANCE, email);
        signIn(EntraTestKeys.sign(EntraTestKeys.accessToken(other).expirationTime(null)), id(other, email))
                .andExpect(status().isUnauthorized());
        signIn(access(other), EntraTestKeys.sign(EntraTestKeys.idToken(other, email).expirationTime(null)))
                .andExpect(status().isForbidden());
    }

    // ---------- E8-SEC-03 : première liaison par un e-mail ASCII seulement ----------

    @Test
    void first_link_refuses_a_non_ascii_email_even_if_it_folds_to_an_existing_account() throws Exception {
        String domain = "@d" + System.nanoTime() + ".entra.test";
        String user = fx.userWithEmail("Karim Benali", Role.ADMIN, "karim.benali" + domain);
        // Signe kelvin U+212A à la place du K : toLowerCase(Locale.ROOT) le ramène à « k ».
        String kelvin = "\u212Aarim.benali" + domain;
        assertThat(kelvin.toLowerCase(java.util.Locale.ROOT)).isEqualTo("karim.benali" + domain);
        String oid = EntraTestKeys.newOid();
        signIn(access(oid), id(oid, kelvin)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("/problems/sign-in-denied"));
        assertThat(fx.entraOid(user)).isNull();
        assertThat(fx.securityPayloads("SSO_LINK", user)).isEmpty();
        assertThat(fx.securityPayloads("LOGIN", user)).isEmpty();
        assertThat(linkedEvents(user)).isZero();
        // Autres rabattements Unicode (s long, i turc sans point, chiffre pleine largeur) : refusés de même.
        for (String folded : List.of("karim.benal\u0131" + domain, "\u017Fara" + domain, "karim\uFF11" + domain)) {
            String other = EntraTestKeys.newOid();
            signIn(access(other), id(other, folded)).andExpect(status().isForbidden());
        }
        assertThat(fx.entraOid(user)).isNull();
        // La vraie adresse (casse et espaces ASCII quelconques) lie toujours le compte.
        signIn(access(oid), id(oid, " KARIM.Benali" + domain + " ")).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(user));
        assertThat(fx.entraOid(user)).isEqualTo(oid);
    }
}
