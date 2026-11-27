package com.freelancehub.shared;

import java.util.Optional;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Appelant du canal service (ADR-0030) : le serveur Next.js lui-même, sans utilisateur. Une authentification de service
 * n'est jamais un utilisateur : {@code CurrentUser.find()} est vide, les API métier la refusent (403) et seul
 * {@code /api/internal/**} l'accepte.
 *
 * @param development jeton HS256 de développement (et non jeton d'application Entra) : seul admis par la connexion de démo
 */
public record ServiceCaller(String name, boolean development) {

    /** Autorité de tout jeton de service. */
    public static final String AUTHORITY = "SERVICE";
    /** Autorité supplémentaire du jeton de service de développement (connexion de démo). */
    public static final String DEV_AUTHORITY = "SERVICE_DEV";

    public static Optional<ServiceCaller> current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof ServiceCaller s ? Optional.of(s) : Optional.empty();
    }
}
