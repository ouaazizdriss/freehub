package com.freelancehub.platform.internal;

import com.freelancehub.shared.Secrets;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Décodeurs des jetons (ADR-0025, ADR-0030).
 * <ul>
 *   <li>Chaîne principale ({@link #jwtDecoder}) : jetons d'accès Entra pour l'API (signature par les clés publiées du
 *       tenant, émetteur, audience, tenant, application appelante = application web) et/ou jetons locaux HS256
 *       (développement). Un jeton est essayé contre chaque décodeur actif ; utilisateur ou service est décidé ensuite
 *       ({@link ServiceTokens}) ;</li>
 *   <li>connexion Entra ({@link EntraTokens}) : jeton d'accès délégué demandé par l'application web, jeton
 *       d'identité émis pour elle.</li>
 * </ul>
 * Application web inconnue ({@code freelancehub.auth.entra.web-client-id} absent, refusé en production) : tout jeton
 * Entra est refusé, sur les deux chaînes.
 * <p>
 * Tout jeton doit porter une expiration ({@code exp}), et un jeton d'accès Entra sa date d'émission ({@code iat}),
 * comparée à la révocation des sessions par identity (E8-SEC-08, E8-SEC-02). Les jetons locaux ne sont jamais acceptés
 * sous le profil {@code prod}, même si leur secret est posé : le décodeur n'est pas construit et le démarrage échoue
 * avant l'ouverture du port (E8-SEC-01).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
class JwtConfig {

    private static final Logger log = LoggerFactory.getLogger(JwtConfig.class);
    static final Pattern GUID = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    @Bean
    JwtDecoder jwtDecoder(AuthProperties props, Environment env) {
        List<JwtDecoder> decoders = new ArrayList<>();
        if (props.entraEnabled()) decoders.add(entraDecoder(props.entra(), apiAccessTokenValidator(props.entra())));
        if (props.devTokensEnabled()) {
            refuseDevTokensInProduction(env);
            decoders.add(devDecoder(props.devTokenSecret()));
        }
        return firstOf(decoders);
    }

    /**
     * E8-SEC-01 : jamais de jetons locaux sous le profil {@code prod}, quelle que soit la configuration ; l'échec survient
     * à la création du contexte, avant le démarrage du serveur web. Défense en profondeur : ProductionChecks refuse déjà
     * le secret, plus tôt encore (avant la création de tout bean).
     */
    static void refuseDevTokensInProduction(Environment env) {
        if (env.matchesProfiles("prod"))
            throw new IllegalStateException("Configuration de production invalide : freelancehub.auth.dev-token-secret "
                    + "(BACKEND_DEV_TOKEN_SECRET) est interdit sous le profil prod ; jetons locaux refusés");
    }

    @Bean
    EntraTokens entraTokens(AuthProperties props) {
        if (!props.entraEnabled()) return EntraTokens.disabled("Entra non configuré");
        if (!props.entraWebClientKnown()) {
            log.warn("[auth] freelancehub.auth.entra.web-client-id absent : tous les jetons Entra sont refusés "
                    + "(API, connexion, canal service).");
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
        decoder.setClaimSetConverter(claimsAsIssued());
        decoder.setJwtValidator(validator);
        return decoder;
    }

    private static final MappedJwtClaimSetConverter DEFAULT_CLAIMS = MappedJwtClaimSetConverter.withDefaults(Map.of());

    /**
     * Conversion par défaut des claims, sauf un point : Spring déduit {@code iat} de {@code exp} (une seconde avant) quand
     * le jeton n'en porte pas. Un jeton sans {@code iat} passerait alors pour émis juste avant son expiration, donc après
     * toute révocation (E8-SEC-02) ; il reste ici sans date d'émission et {@link #issuedAtRequired()} le refuse.
     */
    static Converter<Map<String, Object>, Map<String, Object>> claimsAsIssued() {
        return claims -> {
            Map<String, Object> converted = DEFAULT_CLAIMS.convert(claims);
            if (claims.containsKey(JwtClaimNames.IAT) || converted == null) return converted;
            Map<String, Object> withoutIat = new HashMap<>(converted);
            withoutIat.remove(JwtClaimNames.IAT);
            return withoutIat;
        };
    }

    /**
     * Jetons Entra v2 : émetteur et claim {@code tid} du tenant de l'entreprise, audience de l'API, {@code oid}. Base des
     * jetons d'accès, complétée par le contrôle de l'application appelante ({@link #apiAccessTokenValidator}).
     */
    static OAuth2TokenValidator<Jwt> entraValidator(String tenantId, String audience) {
        String issuer = "https://login.microsoftonline.com/" + tenantId + "/v2.0";
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                expiryRequired(),
                issuedAtRequired(),
                claimEquals("tid", tenantId),
                audienceIs(audience),
                jwt -> jwt.getClaimAsString("oid") != null ? OAuth2TokenValidatorResult.success()
                        : failure("Jeton sans identifiant d'utilisateur (oid)"));
    }

    /**
     * Chaîne principale (API métier, canal service) : jeton Entra de l'API demandé par l'application web ({@code azp} en
     * v2, {@code appid} en v1), seule application admise à appeler Spring : un autre client du tenant est refusé, même
     * avec l'audience de l'API. Jeton délégué ou d'application : décidé ensuite par {@link ServiceTokens}. Application
     * web inconnue : tout est refusé.
     */
    static OAuth2TokenValidator<Jwt> apiAccessTokenValidator(AuthProperties.Entra e) {
        return new DelegatingOAuth2TokenValidator<>(entraValidator(e.tenantId(), e.audience()), callerIs(e.webClientId()));
    }

    /**
     * Connexion (ADR-0030) : jeton d'accès de l'API demandé par l'application web ({@link #apiAccessTokenValidator}),
     * délégué (claim {@code scp} : un utilisateur, pas une application), {@code oid} au format GUID.
     */
    static OAuth2TokenValidator<Jwt> signInAccessTokenValidator(AuthProperties.Entra e) {
        return new DelegatingOAuth2TokenValidator<>(
                apiAccessTokenValidator(e),
                oidIsGuid(),
                jwt -> jwt.hasClaim("scp") ? OAuth2TokenValidatorResult.success()
                        : failure("Jeton délégué attendu (scp absent)"));
    }

    /** Jeton d'identité émis pour l'application web : émetteur, tid, audience = application web, expiration, oid. */
    static OAuth2TokenValidator<Jwt> idTokenValidator(AuthProperties.Entra e) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(e.issuer()),
                expiryRequired(),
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
        dev.setJwtValidator(devValidator());
        return dev;
    }

    /** Jetons locaux : émetteur et audience de Next.js en développement, expiration exigée (signés pour 60 s). */
    static OAuth2TokenValidator<Jwt> devValidator() {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(AuthProperties.DEV_ISSUER),
                expiryRequired(),
                audienceIs(AuthProperties.DEV_AUDIENCE));
    }

    /**
     * E8-SEC-08 : le validateur par défaut ne vérifie {@code exp} que s'il est présent ; un jeton sans expiration resterait
     * valable indéfiniment. Exigé de tous les jetons (Entra l'émet toujours, Next.js aussi pour les jetons locaux).
     */
    static OAuth2TokenValidator<Jwt> expiryRequired() {
        return jwt -> jwt.getExpiresAt() != null ? OAuth2TokenValidatorResult.success() : failure("Jeton sans expiration (exp)");
    }

    /** Date d'émission exigée des jetons d'accès Entra : comparée à la révocation des sessions (E8-SEC-02). */
    static OAuth2TokenValidator<Jwt> issuedAtRequired() {
        return jwt -> jwt.getIssuedAt() != null ? OAuth2TokenValidatorResult.success() : failure("Jeton sans date d'émission (iat)");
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
