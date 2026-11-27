package com.freelancehub.shared;

import java.util.Map;

/**
 * Événement de sécurité (connexion, refus, déconnexion…), journalisé par le module audit dans l'entité
 * « Security », comme {@code securityEvent()} côté Next.js. Jamais de secret ni d'e-mail en clair.
 */
public record SecurityEvent(String action, String actorId, Map<String, Object> details) {

    public SecurityEvent {
        details = details == null ? Map.of() : Map.copyOf(details);
    }
}
