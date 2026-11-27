package com.freelancehub.platform.internal;

import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.SecurityEvent;
import com.freelancehub.shared.ServiceCaller;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import tools.jackson.databind.json.JsonMapper;

/**
 * Chaînes de sécurité (API-SEC-01) : tout est refusé sauf la santé et la vérification publique des codes.
 * Les appels authentifiés portent un jeton Bearer (ADR-0025) : pas de session ni de cookie, donc pas de CSRF.
 * <ul>
 *   <li>{@code POST /api/identity/sign-in/entra} (chaîne dédiée, ADR-0030) : jeton d'accès Entra délégué d'un
 *       utilisateur, même pas encore lié à un compte ; identity vérifie le jeton d'identité et lie le compte ;</li>
 *   <li>{@code /api/internal/**} : jeton de service seulement (canal service, ADR-0030) ;</li>
 *   <li>{@code /api/identity/sign-in/dev} : jeton de service de développement seulement (connexion de démo) ;</li>
 *   <li>autres {@code /api/**} : un utilisateur, relu en base par le convertisseur du module identity ; un jeton de
 *       service y est refusé (403, {@code ACCESS_DENIED}).</li>
 * </ul>
 * Sur les deux chaînes, un jeton Entra n'est admis que demandé par l'application web ({@code azp} ou {@code appid} =
 * {@code freelancehub.auth.entra.web-client-id}, {@link JwtConfig}) : un autre client du tenant reçoit 401.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
class SecurityConfig {

    /** API JSON : aucune ressource active, pas d'intégration dans un cadre. */
    static final String API_CSP = "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'";
    static final String SIGN_IN_PATH = "/api/identity/sign-in/entra";
    static final String ENTRA_SIGN_IN = "ENTRA_SIGN_IN";

    @Bean
    @Order(1)
    SecurityFilterChain entraSignInChain(HttpSecurity http, EntraTokens entra, ApplicationEventPublisher events,
            JsonMapper json) throws Exception {
        return common(http.securityMatcher(SIGN_IN_PATH), events, json)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, SIGN_IN_PATH).hasAuthority(ENTRA_SIGN_IN)
                        .anyRequest().denyAll())
                .oauth2ResourceServer(rs -> rs
                        .jwt(jwt -> jwt.decoder(entra.signInAccessTokens()).jwtAuthenticationConverter(SecurityConfig::entraSignIn))
                        .authenticationEntryPoint(unauthenticated(json)))
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtDecoder decoder,
            Converter<Jwt, ? extends AbstractAuthenticationToken> userConverter, ServiceTokens serviceTokens,
            ApplicationEventPublisher events, JsonMapper json) throws Exception {
        Converter<Jwt, AbstractAuthenticationToken> bearer = jwt -> {
            ServiceCaller caller = serviceTokens.caller(jwt);
            return caller != null ? new ServiceTokens.ServiceAuthentication(caller) : userConverter.convert(jwt);
        };
        return common(http, events, json)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/api/verify/**").permitAll()
                        // Jours fériés : données publiques (page publique de vérification d'un code).
                        .requestMatchers(HttpMethod.GET, "/api/calendar/holidays").permitAll()
                        // Canal service : aucun jeton d'utilisateur (ADR-0030).
                        .requestMatchers("/api/internal/**").hasAuthority(ServiceCaller.AUTHORITY)
                        // Connexion de démo : jeton de service local seulement, donc jamais en production.
                        .requestMatchers("/api/identity/sign-in/dev").hasAuthority(ServiceCaller.DEV_AUTHORITY)
                        // API métier : un utilisateur, jamais un jeton de service.
                        .requestMatchers("/api/**").access(SecurityConfig::userOnly)
                        .anyRequest().denyAll())
                .oauth2ResourceServer(rs -> rs
                        .jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(bearer))
                        .authenticationEntryPoint(unauthenticated(json)))
                .build();
    }

    /** En-têtes, absence de session et réponses d'erreur communs aux deux chaînes. */
    private static HttpSecurity common(HttpSecurity http, ApplicationEventPublisher events, JsonMapper json) throws Exception {
        return http
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(unauthenticated(json))
                        .accessDeniedHandler(accessDenied(events, json)))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(c -> c.disable())
                .headers(h -> h
                        .contentSecurityPolicy(csp -> csp.policyDirectives(API_CSP))
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.NO_REFERRER))
                        .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(63_072_000))
                        .permissionsPolicyHeader(p -> p.policy("camera=(), microphone=(), geolocation=()")))
                .formLogin(f -> f.disable())
                .httpBasic(b -> b.disable());
    }

    private static AuthenticationEntryPoint unauthenticated(JsonMapper json) {
        return (req, res, e) -> ProblemHandler.write(res, json, new ApiException.Unauthenticated(), req.getRequestURI());
    }

    private static AccessDeniedHandler accessDenied(ApplicationEventPublisher events, JsonMapper json) {
        return (req, res, ex) -> {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("path", req.getRequestURI());
            CurrentUser.find().ifPresent(u -> details.put("role", u.role().name()));
            events.publishEvent(new SecurityEvent("ACCESS_DENIED", CurrentUser.find().map(CurrentUser::id).orElse(null), details));
            ProblemHandler.write(res, json, new ApiException.Forbidden(), req.getRequestURI());
        };
    }

    /** Jeton délégué vérifié par la chaîne de connexion : aucun compte n'est encore associé. */
    private static AbstractAuthenticationToken entraSignIn(Jwt jwt) {
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(ENTRA_SIGN_IN)), jwt.getClaimAsString("oid"));
    }

    /** Un utilisateur relu en base par identity ; ni anonyme, ni jeton de service. */
    static AuthorizationResult userOnly(Supplier<? extends Authentication> authentication, RequestAuthorizationContext context) {
        Authentication a = authentication.get();
        return new AuthorizationDecision(a != null && a.isAuthenticated() && a.getPrincipal() instanceof CurrentUser);
    }
}
