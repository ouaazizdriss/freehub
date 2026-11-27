package com.freelancehub.identity.internal;

import com.freelancehub.identity.Account;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Role;
import com.freelancehub.shared.SecurityEvent;
import java.util.Map;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/identity")
class IdentityController {

    private final AccountRepository accounts;
    private final ApplicationEventPublisher events;

    IdentityController(AccountRepository accounts, ApplicationEventPublisher events) {
        this.accounts = accounts;
        this.events = events;
    }

    /**
     * Utilisateur courant (relu en base). {@code sessionVersion} permet au frontend de vérifier sa propre
     * session (révocation immédiate, y compris avec un jeton Entra qui ne la porte pas).
     */
    @GetMapping("/me")
    Me me() {
        return accounts.find(CurrentUser.get().id()).map(Me::of).orElseThrow(ApiException.Unauthenticated::new);
    }

    record Me(String id, String name, String email, Role role, String freelancerId, int sessionVersion) {
        static Me of(Account a) {
            return new Me(a.id(), a.name(), a.email(), a.role(), a.freelancerId(), a.sessionVersion());
        }
    }

    /**
     * Déconnexion : toutes les sessions sont révoquées, y compris les copies du jeton : version de session + 1 (jetons
     * locaux, sessions Next.js) et borne de révocation des jetons Entra, qui refuse tout jeton d'accès émis avant
     * (E8-SEC-02, {@link BearerUserConverter}).
     */
    @PostMapping("/logout")
    @Transactional
    ResponseEntity<Void> logout() {
        CurrentUser user = CurrentUser.get();
        accounts.revokeSessions(user.id());
        events.publishEvent(new SecurityEvent("LOGOUT", user.id(), Map.of()));
        return ResponseEntity.noContent().build();
    }
}
