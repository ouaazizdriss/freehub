package com.freelancehub.platform.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Jetons Entra : tenant, émetteur, audience et oid exigés (ADR-0025, critère E1) ; application appelante = application
 * web sur la chaîne principale (E8b) ; jetons de la connexion (ADR-0030).
 */
class EntraValidatorTest {

    static final String TENANT = "11111111-2222-3333-4444-555555555555";
    static final String AUDIENCE = "api://freelance-hub";

    private static Jwt jwt(String issuer, String tid, String aud, String oid) {
        Jwt.Builder b = Jwt.withTokenValue("t").header("alg", "RS256").issuer(issuer).audience(List.of(aud))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).claim("tid", tid);
        if (oid != null) b.claim("oid", oid);
        return b.build();
    }

    @Test
    void only_tokens_of_the_company_tenant_for_this_api_are_accepted() {
        var v = JwtConfig.entraValidator(TENANT, AUDIENCE);
        String iss = "https://login.microsoftonline.com/" + TENANT + "/v2.0";
        assertThat(v.validate(jwt(iss, TENANT, AUDIENCE, "oid-1")).hasErrors()).isFalse();
        assertThat(v.validate(jwt(iss, "other-tenant", AUDIENCE, "oid-1")).hasErrors()).isTrue();
        assertThat(v.validate(jwt("https://login.microsoftonline.com/common/v2.0", TENANT, AUDIENCE, "oid-1")).hasErrors()).isTrue();
        assertThat(v.validate(jwt(iss, TENANT, "api://other", "oid-1")).hasErrors()).isTrue();
        assertThat(v.validate(jwt(iss, TENANT, AUDIENCE, null)).hasErrors()).isTrue();
    }

    private static final String WEB = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    private static final String OID = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0";
    private static final AuthProperties.Entra ENTRA = new AuthProperties.Entra(TENANT, AUDIENCE, WEB, null, null);

    private static Jwt.Builder token(String aud) {
        return Jwt.withTokenValue("t").header("alg", "RS256").issuer("https://login.microsoftonline.com/" + TENANT + "/v2.0")
                .audience(List.of(aud)).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).claim("tid", TENANT)
                .claim("oid", OID);
    }

    @Test
    void sign_in_access_token_is_delegated_and_requested_by_the_web_app() {
        var v = JwtConfig.signInAccessTokenValidator(ENTRA);
        assertThat(v.validate(token(AUDIENCE).claim("scp", "access_as_user").claim("azp", WEB).build()).hasErrors()).isFalse();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "access_as_user").claim("appid", WEB).build()).hasErrors()).isFalse();
        assertThat(v.validate(token(AUDIENCE).claim("azp", WEB).build()).hasErrors()).as("jeton d'application").isTrue();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "x").claim("azp", "other-app").build()).hasErrors()).isTrue();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "x").build()).hasErrors()).as("appelant inconnu").isTrue();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "x").claim("azp", WEB).claim("oid", "not-a-guid").build()).hasErrors()).isTrue();
        assertThat(v.validate(token(WEB).claim("scp", "x").claim("azp", WEB).build()).hasErrors()).as("audience").isTrue();
    }

    @Test
    void api_tokens_of_the_main_chain_are_requested_by_the_web_app() {
        var v = JwtConfig.apiAccessTokenValidator(ENTRA);
        assertThat(v.validate(token(AUDIENCE).claim("scp", "access_as_user").claim("azp", WEB).build()).hasErrors()).isFalse();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "access_as_user").claim("appid", WEB).build()).hasErrors())
                .as("jeton v1 (appid)").isFalse();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "access_as_user").claim("azp", "other-app").build()).hasErrors())
                .as("autre application du tenant").isTrue();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "access_as_user").claim("appid", "other-app").build()).hasErrors())
                .as("autre application, jeton v1").isTrue();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "access_as_user").claim("azp", "other-app").claim("appid", WEB).build())
                .hasErrors()).as("azp prioritaire sur appid").isTrue();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "access_as_user").build()).hasErrors()).as("ni azp ni appid").isTrue();
        // Contrôles de base conservés (tenant, audience).
        assertThat(v.validate(token("api://other").claim("scp", "x").claim("azp", WEB).build()).hasErrors()).as("audience").isTrue();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "x").claim("azp", WEB).claim("tid", "other-tenant").build()).hasErrors())
                .as("tenant").isTrue();
        // Jeton d'application de l'application web : admis ici, son rôle est vérifié par ServiceTokens.
        assertThat(v.validate(token(AUDIENCE).claim("azp", WEB).claim("roles", List.of("FreelanceHub.Service")).build())
                .hasErrors()).isFalse();
    }

    @Test
    void unknown_web_app_refuses_every_entra_token_of_the_main_chain() {
        var v = JwtConfig.apiAccessTokenValidator(new AuthProperties.Entra(TENANT, AUDIENCE, " ", null, null));
        assertThat(v.validate(token(AUDIENCE).claim("scp", "access_as_user").claim("azp", WEB).build()).hasErrors()).isTrue();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "access_as_user").claim("appid", WEB).build()).hasErrors()).isTrue();
        assertThat(v.validate(token(AUDIENCE).claim("scp", "access_as_user").build()).hasErrors()).isTrue();
    }

    @Test
    void identity_token_is_issued_for_the_web_app_of_the_tenant() {
        var v = JwtConfig.idTokenValidator(ENTRA);
        assertThat(v.validate(token(WEB).build()).hasErrors()).isFalse();
        assertThat(v.validate(token(AUDIENCE).build()).hasErrors()).isTrue();
        assertThat(v.validate(token(WEB).claim("tid", "other-tenant").build()).hasErrors()).isTrue();
        assertThat(v.validate(token(WEB).claim("oid", "x").build()).hasErrors()).isTrue();
        assertThat(v.validate(token(WEB).issuedAt(Instant.now().minusSeconds(7200)).expiresAt(Instant.now().minusSeconds(3600)).build())
                .hasErrors()).as("expiré").isTrue();
    }

    @Test
    void tenant_id_is_compared_in_lower_case_and_web_client_is_optional() {
        var entra = new AuthProperties.Entra(" " + TENANT.toUpperCase() + " ", AUDIENCE, " ", " ", "");
        assertThat(entra.tenantId()).isEqualTo(TENANT);
        assertThat(entra.webClientId()).isNull();
        assertThat(entra.serviceRole()).isEqualTo("FreelanceHub.Service");
        assertThat(entra.keysUri()).isEqualTo("https://login.microsoftonline.com/" + TENANT + "/discovery/v2.0/keys");
        assertThat(new AuthProperties(entra, null).entraWebClientKnown()).isFalse();
    }

    @Test
    void production_refuses_dev_tokens_and_requires_entra() {
        Map<String, String> env = Map.of("freelancehub.auth.dev-token-secret", "x".repeat(40));
        assertThat(ProductionChecks.configurationProblems(k -> env.getOrDefault(k, "")))
                .anyMatch(p -> p.contains("dev-token-secret"))
                .anyMatch(p -> p.contains("ADR-0025"));
    }

    // ---------- E8-SEC-01 : jamais de décodeur de jetons locaux sous le profil prod ----------

    @Test
    void dev_token_decoder_is_refused_under_prod_even_with_its_secret() {
        AuthProperties devOnly = new AuthProperties(null, "x".repeat(40));
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        assertThatThrownBy(() -> new JwtConfig().jwtDecoder(devOnly, prod))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dev-token-secret").hasMessageNotContaining("x".repeat(40));
        AuthProperties both = new AuthProperties(ENTRA, "x".repeat(40));
        assertThatThrownBy(() -> new JwtConfig().jwtDecoder(both, prod)).isInstanceOf(IllegalStateException.class);
        // Sans le profil prod (développement, e2e) : décodeur construit ; avec Entra seul sous prod : construit.
        assertThat(new JwtConfig().jwtDecoder(devOnly, new MockEnvironment())).isNotNull();
        assertThat(new JwtConfig().jwtDecoder(new AuthProperties(ENTRA, ""), prod)).isNotNull();
    }

    // ---------- E8-SEC-08 : exp exigé de tous les jetons, iat des jetons d'accès Entra ----------

    private static Jwt.Builder withoutTimes(String aud) {
        return Jwt.withTokenValue("t").header("alg", "RS256").issuer("https://login.microsoftonline.com/" + TENANT + "/v2.0")
                .audience(List.of(aud)).claim("tid", TENANT).claim("oid", OID).claim("scp", "access_as_user").claim("azp", WEB);
    }

    @Test
    void entra_tokens_without_expiry_or_issue_time_are_refused() {
        var api = JwtConfig.apiAccessTokenValidator(ENTRA);
        var signIn = JwtConfig.signInAccessTokenValidator(ENTRA);
        Instant now = Instant.now();
        Jwt complete = withoutTimes(AUDIENCE).issuedAt(now).expiresAt(now.plusSeconds(300)).build();
        Jwt noExpiry = withoutTimes(AUDIENCE).issuedAt(now).build();
        Jwt noIssueTime = withoutTimes(AUDIENCE).expiresAt(now.plusSeconds(300)).build();
        for (var v : List.of(api, signIn)) {
            assertThat(v.validate(complete).hasErrors()).isFalse();
            assertThat(v.validate(noExpiry).hasErrors()).as("sans exp").isTrue();
            assertThat(v.validate(noIssueTime).hasErrors()).as("sans iat").isTrue();
        }
        var id = JwtConfig.idTokenValidator(ENTRA);
        assertThat(id.validate(withoutTimes(WEB).issuedAt(now).expiresAt(now.plusSeconds(300)).build()).hasErrors()).isFalse();
        assertThat(id.validate(withoutTimes(WEB).issuedAt(now).build()).hasErrors()).as("jeton d'identité sans exp").isTrue();
    }

    @Test
    void a_missing_issue_time_is_never_deduced_from_the_expiry() {
        // Spring déduirait iat = exp - 1 s : le jeton passerait pour émis après toute révocation (E8-SEC-02).
        Instant exp = Instant.parse("2026-11-26T12:00:00Z");
        Map<String, Object> converted = JwtConfig.claimsAsIssued().convert(Map.of("exp", java.util.Date.from(exp), "oid", OID));
        assertThat(converted).containsEntry("exp", exp).doesNotContainKey("iat");
        Instant iat = exp.minusSeconds(3600);
        assertThat(JwtConfig.claimsAsIssued().convert(Map.of("exp", java.util.Date.from(exp), "iat", java.util.Date.from(iat))))
                .containsEntry("iat", iat);
    }

    @Test
    void dev_tokens_without_expiry_are_refused() {
        var v = JwtConfig.devValidator();
        Jwt.Builder dev = Jwt.withTokenValue("t").header("alg", "HS256").issuer(AuthProperties.DEV_ISSUER)
                .audience(List.of(AuthProperties.DEV_AUDIENCE)).subject("user-1").claim("sv", 0).issuedAt(Instant.now());
        assertThat(v.validate(dev.expiresAt(Instant.now().plusSeconds(60)).build()).hasErrors()).isFalse();
        assertThat(v.validate(Jwt.withTokenValue("t").header("alg", "HS256").issuer(AuthProperties.DEV_ISSUER)
                .audience(List.of(AuthProperties.DEV_AUDIENCE)).subject("user-1").claim("sv", 0).build()).hasErrors())
                .as("sans exp").isTrue();
    }
}
