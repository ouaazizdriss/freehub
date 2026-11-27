package com.freelancehub.shared;

import java.util.Optional;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Utilisateur de la requête, relu en base à chaque appel (rôle et état actif ne viennent jamais du jeton).
 * {@code freelancerId} : fiche freelance liée, pour le rôle FREELANCE.
 */
public record CurrentUser(String id, String name, String email, Role role, String freelancerId) {

    public boolean is(Role... roles) {
        for (Role r : roles) if (r == role) return true;
        return false;
    }

    /** Utilisateur authentifié de la requête en cours. */
    public static CurrentUser get() {
        return find().orElseThrow(() -> new ApiException.Unauthenticated());
    }

    public static Optional<CurrentUser> find() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof CurrentUser u ? Optional.of(u) : Optional.empty();
    }

    /** Refuse (403) si le rôle n'est pas parmi ceux autorisés. */
    public CurrentUser require(Role... roles) {
        if (!is(roles)) throw new ApiException.Forbidden();
        return this;
    }

    /**
     * Données personnelles d'une personne (export RGPD, droit d'accès) : le freelance pour lui-même, ou l'Admin ; 403
     * pour les autres rôles, 404 pour la fiche d'un autre freelance (pas de fuite d'existence). La personne est désignée
     * par sa fiche ({@code freelancerId}) ou, à défaut, par son compte ({@code userId}).
     */
    public CurrentUser requirePersonalDataOf(String freelancerId, String userId) {
        require(Role.FREELANCE, Role.ADMIN);
        boolean own = freelancerId != null ? freelancerId.equals(this.freelancerId) : userId != null && userId.equals(id);
        if (role == Role.FREELANCE && !own) throw new ApiException.NotFound();
        return this;
    }
}
