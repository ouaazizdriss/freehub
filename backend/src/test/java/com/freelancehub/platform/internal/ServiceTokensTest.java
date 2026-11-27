package com.freelancehub.platform.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.freelancehub.shared.ServiceCaller;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

/** Jeton de service ou d'utilisateur (ADR-0030) : décidé après décodage, jamais un jeton de service pris pour un utilisateur. */
class ServiceTokensTest {

    static final String TENANT = "11111111-2222-3333-4444-555555555555";
    static final String WEB = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    static final ServiceTokens TOKENS = new ServiceTokens(new AuthProperties(
            new AuthProperties.Entra(TENANT, "api://freelance-hub", WEB, null, null), "x".repeat(40)));

    private static Jwt.Builder dev() {
        return Jwt.withTokenValue("t").header("alg", "HS256").claim("iss", AuthProperties.DEV_ISSUER)
                .audience(List.of(AuthProperties.DEV_AUDIENCE)).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
    }

    private static Jwt.Builder entra() {
        return Jwt.withTokenValue("t").header("alg", "RS256").claim("iss", "https://login.microsoftonline.com/" + TENANT + "/v2.0")
                .audience(List.of("api://freelance-hub")).claim("tid", TENANT).claim("oid", "sp-oid")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600));
    }

    @Test
    void development_service_token_needs_both_the_claim_and_the_subject() {
        assertThat(TOKENS.caller(dev().subject("service:next").claim("svc", true).build()))
                .isEqualTo(new ServiceCaller("next", true));
        assertThat(TOKENS.caller(dev().subject("user-1").claim("sv", 0).build())).as("jeton d'utilisateur").isNull();
        assertThat(TOKENS.caller(dev().subject("service:next").claim("sv", 0).build())).as("sans svc : utilisateur (inconnu)").isNull();
        for (Jwt forged : List.of(dev().subject("user-1").claim("svc", true).build(), dev().subject("service:next").claim("svc", false).build(),
                dev().subject("service:next").claim("svc", "true").build())) {
            assertThatThrownBy(() -> TOKENS.caller(forged)).isInstanceOf(InvalidBearerTokenException.class);
        }
    }

    @Test
    void entra_application_token_of_the_web_app_with_the_role_is_a_service() {
        assertThat(TOKENS.caller(entra().claim("azp", WEB).claim("roles", List.of("FreelanceHub.Service")).claim("idtyp", "app").build()))
                .isEqualTo(new ServiceCaller("next", false));
        assertThat(TOKENS.caller(entra().claim("appid", WEB).claim("roles", List.of("Autre", "FreelanceHub.Service")).build()))
                .as("jeton v1, sans idtyp").isEqualTo(new ServiceCaller("next", false));
        // Délégué (scp) : toujours un utilisateur, même avec le rôle.
        assertThat(TOKENS.caller(entra().claim("scp", "access_as_user").claim("azp", WEB).claim("roles", List.of("FreelanceHub.Service")).build()))
                .isNull();
        for (Jwt refused : List.of(
                entra().claim("azp", "other-app").claim("roles", List.of("FreelanceHub.Service")).build(),
                entra().claim("azp", WEB).claim("roles", List.of("Other.Role")).build(),
                entra().claim("azp", WEB).build(),
                entra().claim("azp", WEB).claim("roles", List.of("FreelanceHub.Service")).claim("idtyp", "user").build())) {
            assertThatThrownBy(() -> TOKENS.caller(refused)).isInstanceOf(InvalidBearerTokenException.class);
        }
    }

    @Test
    void without_a_known_web_app_no_entra_service_token_is_accepted() {
        ServiceTokens tokens = new ServiceTokens(new AuthProperties(new AuthProperties.Entra(TENANT, "api://freelance-hub", null, null, null), null));
        assertThatThrownBy(() -> tokens.caller(entra().claim("azp", WEB).claim("roles", List.of("FreelanceHub.Service")).build()))
                .isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    void service_authentication_is_never_a_user() {
        var auth = new ServiceTokens.ServiceAuthentication(new ServiceCaller("next", false));
        assertThat(auth.isAuthenticated()).isTrue();
        assertThat(auth.getAuthorities()).extracting(a -> a.getAuthority()).containsExactly(ServiceCaller.AUTHORITY);
        assertThat(new ServiceTokens.ServiceAuthentication(new ServiceCaller("next", true)).getAuthorities())
                .extracting(a -> a.getAuthority()).containsExactly(ServiceCaller.AUTHORITY, ServiceCaller.DEV_AUTHORITY);
        assertThat(auth.getPrincipal()).isInstanceOf(ServiceCaller.class);
    }
}
