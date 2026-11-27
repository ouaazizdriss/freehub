package com.freelancehub.platform.internal;

import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Authentification des appels (ADR-0025, ADR-0030).
 * <ul>
 *   <li>{@code entra.tenant-id} et {@code entra.audience} : jetons d'accès Entra transmis par Next.js (production) ;</li>
 *   <li>{@code entra.web-client-id} : identifiant de l'application web Next.js. Seule application appelante admise
 *       ({@code azp} ou {@code appid} des jetons d'accès : API métier, connexion, canal service) et audience des jetons
 *       d'identité de la connexion ; absente, tout jeton Entra est refusé. Obligatoire en production avec Entra ;</li>
 *   <li>{@code entra.service-role} : rôle d'application du jeton de service (défaut {@code FreelanceHub.Service}) ;</li>
 *   <li>{@code entra.jwk-set-uri} : tests seulement (clés de test) ; vide = clés publiées du tenant. Refusé en
 *       production ({@code ProductionChecks}) ;</li>
 *   <li>{@code dev-token-secret} : jetons HS256 signés par Next.js en local et en test (connexion de démo, e2e), dont
 *       le jeton de service de développement. Refusé au démarrage en production ({@code ProductionChecks}).</li>
 * </ul>
 */
@ConfigurationProperties("freelancehub.auth")
record AuthProperties(Entra entra, String devTokenSecret) {

    static final String DEV_ISSUER = "freelance-hub-next-dev";
    static final String DEV_AUDIENCE = "freelance-hub-api";
    /** Jeton de service de développement : sujet et claim qui le distinguent d'un jeton d'utilisateur (ADR-0030). */
    static final String DEV_SERVICE_SUBJECT = "service:next";
    static final String DEV_SERVICE_CLAIM = "svc";
    static final String DEFAULT_SERVICE_ROLE = "FreelanceHub.Service";

    record Entra(String tenantId, String audience, String webClientId, String serviceRole, String jwkSetUri) {

        Entra {
            // Un GUID ne dépend pas de la casse ; Entra émet le tenant en minuscules dans iss et tid.
            tenantId = tenantId == null ? null : tenantId.trim().toLowerCase(Locale.ROOT);
            webClientId = webClientId == null || webClientId.isBlank() ? null : webClientId.trim();
            serviceRole = serviceRole == null || serviceRole.isBlank() ? DEFAULT_SERVICE_ROLE : serviceRole.trim();
            jwkSetUri = jwkSetUri == null || jwkSetUri.isBlank() ? null : jwkSetUri.trim();
        }

        String issuer() {
            return "https://login.microsoftonline.com/" + tenantId + "/v2.0";
        }

        /** Clés publiées du tenant ; une autre adresse n'est admise qu'en test. */
        String keysUri() {
            return jwkSetUri != null ? jwkSetUri : "https://login.microsoftonline.com/" + tenantId + "/discovery/v2.0/keys";
        }
    }

    boolean devTokensEnabled() {
        return devTokenSecret != null && !devTokenSecret.isBlank();
    }

    boolean entraEnabled() {
        return entra != null && entra.tenantId() != null && !entra.tenantId().isBlank();
    }

    /** Connexion Entra et jeton de service Entra : il faut connaître l'application web. */
    boolean entraWebClientKnown() {
        return entraEnabled() && entra.webClientId() != null;
    }
}
