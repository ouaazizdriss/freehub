package com.freelancehub.platform.internal;

import com.freelancehub.shared.Secrets;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Décodeurs des jetons (ADR-0025, ADR-0030).
 * <ul>
 *   <li>Chaîne principale ({@link #jwtDecoder}) : jetons d'accès Entra pour l'API (signature par les clés publiées du
 *       tenant, émetteur, audience, tenant) et/ou jetons locaux HS256 (développement). Un jeton est essayé contre
 *       chaque décodeur actif ; utilisateur ou service est décidé ensuite ({@link ServiceTokens}) ;</li>
 *   <li>connexion Entra ({@link EntraTokens}) : jeton d'accès délégué demandé par l'application web, jeton
 *       d'identité émis pour elle.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
class JwtConfig {

    private static final Logger log = LoggerFactory.getLogger(JwtConfig.class);
    static final Pattern GUID = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    @Bean
    JwtDecoder jwtDecoder(AuthProperties props) {
        List<JwtDecoder> decoders = new ArrayList<>();
        if (props.entraEnabled()) decoders.add(entraDecoder(props.entra(), entraValidator(props.entra().tenantId(), props.entra().audience())));
        if (props.devTokensEnabled()) decoders.add(devDecoder(props.devTokenSecret()));
        return firstOf(decoders);
    }

    @Bean
    EntraTokens entraTokens(AuthProperties props) {
        if (!props.entraEnabled()) return EntraTokens.disabled("Entra non configuré");
        if (!props.entraWebClientKnown()) {
            log.warn("[auth] freelancehub.auth.entra.web-client-id absent : connexion Entra par Spring et jeton de service Entra refusés.");
            return EntraTokens.disabled("Application web Entra non configurée");
        }
        AuthProperties.Entra e = props.entra();
        return new EntraTokens(entraDecoder(e, signInAccessTokenValidator(e)), entraDecoder(e, idTokenValidator(e)));
    }

    /** Décodeurs essayés dans l'ordre ; le dernier refus est renvoyé. Aucun décodeur : tout est refusé. */
    static JwtDecoder firstOf(List<JwtDecoder> decoders) {
        if (decoders.isEmpty()) {
            return token -> { throw new JwtException("Aucune méthode d'authentification configurée"); };
        }
        return token -> {
            JwtException last = null;
            for (JwtDecoder d : decoders) {
                try {
                    return d.decode(token);
                } catch (JwtException e) {
                    last = e;
                }
            }
            throw last;
        };
    }

    /** Clés publiées du tenant (RS256) ; en test seulement, clés servies par {@code entra.jwk-set-uri}. */
    static NimbusJwtDecoder entraDecoder(AuthProperties.Entra entra, OAuth2TokenValidator<Jwt> validator) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(entra.keysUri()).jwsAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(validator);
        return decoder;
    }

    /** Jetons Entra v2 : émetteur et claim {@code tid} du tenant de l'entreprise, audience de l'API. */
    static OAuth2TokenValidator<Jwt> entraValidator(String tenantId, String audience) {
        String issuer = "https://login.microsoftonline.com/" + tenantId + "/v2.0";
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                claimEquals("tid", tenantId),
                audienceIs(audience),
                jwt -> jwt.getClaimAsString("oid") != null ? OAuth2TokenValidatorResult.success()
                        : failure("Jeton sans identifiant d'utilisateur (oid)"));
    }

    /**
     * Connexion (ADR-0030) : jeton d'accès de l'API, délégué (claim {@code scp} : un utilisateur, pas une application),
     * {@code oid} au format GUID, demandé par l'application web ({@code azp} en v2, {@code appid} en v1).
     */
    static OAuth2TokenValidator<Jwt> signInAccessTokenValidator(AuthProperties.Entra e) {
        return new DelegatingOAuth2TokenValidator<>(
                entraValidator(e.tenantId(), e.audience()),
                oidIsGuid(),
                jwt -> jwt.hasClaim("scp") ? OAuth2TokenValidatorResult.success()
                        : failure("Jeton délégué attendu (scp absent)"),
                callerIs(e.webClientId()));
    }

    /** Jeton d'identité émis pour l'application web : émetteur, tid, audience = application web, expiration, oid. */
    static OAuth2TokenValidator<Jwt> idTokenValidator(AuthProperties.Entra e) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(e.issuer()),
                claimEquals("tid", e.tenantId()),
                audienceIs(e.webClientId()),
                oidIsGuid());
    }

    static NimbusJwtDecoder devDecoder(String secret) {
        if (secret.length() < Secrets.MIN_LENGTH)
            throw new IllegalStateException("freelancehub.auth.dev-token-secret : 32 caractères minimum");
        NimbusJwtDecoder dev = NimbusJwtDecoder
                .withSecretKey(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
                .macAlgorithm(MacAlgorithm.HS256).build();
        dev.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(AuthProperties.DEV_ISSUER),
                audienceIs(AuthProperties.DEV_AUDIENCE)));
        return dev;
    }

    /** Application appelante : {@code azp} (jetons v2), à défaut {@code appid} (v1). */
    static String caller(Jwt jwt) {
        String azp = jwt.getClaimAsString("azp");
        return azp != null ? azp : jwt.getClaimAsString("appid");
    }

    private static OAuth2TokenValidator<Jwt> callerIs(String clientId) {
        return jwt -> clientId != null && clientId.equals(caller(jwt)) ? OAuth2TokenValidatorResult.success()
                : failure("Application appelante non autorisée");
    }

    private static OAuth2TokenValidator<Jwt> oidIsGuid() {
        return jwt -> {
            String oid = jwt.getClaimAsString("oid");
            return oid != null && GUID.matcher(oid.toLowerCase(Locale.ROOT)).matches() ? OAuth2TokenValidatorResult.success()
                    : failure("Identifiant d'utilisateur (oid) invalide");
        };
    }

    private static OAuth2TokenValidator<Jwt> audienceIs(String audience) {
        return jwt -> audience != null && jwt.getAudience() != null && jwt.getAudience().contains(audience)
                ? OAuth2TokenValidatorResult.success() : failure("Audience invalide");
    }

    private static OAuth2TokenValidator<Jwt> claimEquals(String claim, String expected) {
        return jwt -> expected.equals(jwt.getClaimAsString(claim))
                ? OAuth2TokenValidatorResult.success() : failure("Claim " + claim + " invalide");
    }

    private static OAuth2TokenValidatorResult failure(String message) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", message, null));
    }

}
