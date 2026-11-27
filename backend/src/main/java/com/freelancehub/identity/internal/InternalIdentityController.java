package com.freelancehub.identity.internal;

import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.SecurityEvent;
import com.freelancehub.shared.ServiceCaller;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Canal service du module identity (ADR-0030) : jeton de service seulement ({@code /api/internal/**}). */
@RestController
@RequestMapping("/api/internal/identity")
class InternalIdentityController {

    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    private final AccountRepository accounts;
    private final ApplicationEventPublisher events;

    InternalIdentityController(AccountRepository accounts, ApplicationEventPublisher events) {
        this.accounts = accounts;
        this.events = events;
    }

    /**
     * Déconnexion quand le jeton de l'utilisateur ne peut être ni utilisé ni renouvelé : toutes les sessions du compte
     * sont révoquées ({@code sessionVersion} + 1), événement {@code LOGOUT} au nom du titulaire. 404 si le compte n'existe pas.
     */
    @PostMapping("/users/{id}/revoke-sessions")
    @Transactional
    ResponseEntity<Void> revokeSessions(@PathVariable String id) {
        ServiceCaller.current().orElseThrow(ApiException.Forbidden::new);
        if (!ID.matcher(id).matches() || !accounts.revoke(id)) throw new ApiException.NotFound();
        events.publishEvent(new SecurityEvent("LOGOUT", id, Map.of()));
        return ResponseEntity.noContent().build();
    }
}
