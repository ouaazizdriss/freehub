package com.freelancehub.platform.internal;

import com.freelancehub.shared.ServiceCaller;
import java.util.Collection;
import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

/**
 * Jetons de service (ADR-0030), reconnus après décodage par la chaîne principale :
 * <ul>
 *   <li>développement et e2e : jeton HS256 local (même secret, émetteur et audience que les jetons d'utilisateur) avec
 *       {@code svc = true} et {@code sub = "service:next"} ;</li>
 *   <li>production : jeton d'application Entra (flux client credentials) : pas de {@code scp} (aucun utilisateur),
 *       appelant ({@code azp} ou {@code appid}) = application web, rôle d'application {@code service-role}.</li>
 * </ul>
 * Tout autre jeton est un jeton d'utilisateur, relu en base par identity. Un jeton qui se présente comme jeton de service
 * sans en remplir les conditions est refusé (401), jamais traité comme un utilisateur.
 */
@Component
class ServiceTokens {

    private final AuthProperties props;

    ServiceTokens(AuthProperties props) {
        this.props = props;
    }

    /** Appelant de service, ou {@code null} pour un jeton d'utilisateur. */
    ServiceCaller caller(Jwt jwt) {
        if (AuthProperties.DEV_ISSUER.equals(jwt.getClaimAsString("iss"))) {
            if (!jwt.hasClaim(AuthProperties.DEV_SERVICE_CLAIM)) return null;
            if (Boolean.TRUE.equals(jwt.getClaim(AuthProperties.DEV_SERVICE_CLAIM))
                    && AuthProperties.DEV_SERVICE_SUBJECT.equals(jwt.getSubject())) {
                return new ServiceCaller("next", true);
            }
            throw new InvalidBearerTokenException("Jeton de service invalide");
        }
        // Jeton Entra : un jeton délégué (scp) porte toujours un utilisateur.
        if (jwt.hasClaim("scp")) return null;
        String webClient = props.entraEnabled() ? props.entra().webClientId() : null;
        String type = jwt.getClaimAsString("idtyp");
        if (webClient != null && webClient.equals(JwtConfig.caller(jwt)) && hasRole(jwt, props.entra().serviceRole())
                && (type == null || "app".equals(type))) {
            return new ServiceCaller("next", false);
        }
        throw new InvalidBearerTokenException("Jeton d'application non autorisé");
    }

    private static boolean hasRole(Jwt jwt, String role) {
        List<String> roles = jwt.getClaimAsStringList("roles");
        return roles != null && roles.contains(role);
    }

    /** Authentification sans utilisateur : autorité {@code SERVICE} (+ {@code SERVICE_DEV} pour le jeton local). */
    static final class ServiceAuthentication extends AbstractAuthenticationToken {

        private final ServiceCaller caller;

        ServiceAuthentication(ServiceCaller caller) {
            super(authorities(caller));
            this.caller = caller;
            setAuthenticated(true);
        }

        private static Collection<? extends GrantedAuthority> authorities(ServiceCaller caller) {
            return caller.development()
                    ? List.of(new SimpleGrantedAuthority(ServiceCaller.AUTHORITY), new SimpleGrantedAuthority(ServiceCaller.DEV_AUTHORITY))
                    : List.of(new SimpleGrantedAuthority(ServiceCaller.AUTHORITY));
        }

        @Override
        public Object getCredentials() {
            return null;
        }

        @Override
        public Object getPrincipal() {
            return caller;
        }
    }
}
