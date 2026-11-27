package com.freelancehub.platform.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

/** Jetons Entra : tenant, émetteur, audience et oid exigés (ADR-0025, critère E1) ; jetons de la connexion (ADR-0030). */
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
}
