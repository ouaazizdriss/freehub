package com.freelancehub.identity;

/**
 * Événements du module identity (ADR-0030). Les connexions, refus et déconnexions sont des événements de sécurité
 * ({@code SecurityEvent} : {@code SSO_LINK}, {@code LOGIN}, {@code LOGIN_DENIED}, {@code LOGOUT}), écrits par audit.
 */
public final class IdentityEvents {

    private IdentityEvents() {}

    /**
     * Première connexion Entra : le compte vient d'être lié à son identité Microsoft. Publié dans la transaction de la
     * liaison ; module notification basculé : e-mail d'alerte au titulaire après commit (texte de {@code src/auth.ts}),
     * sinon Next.js l'envoie à partir de la réponse de la connexion. Destinataire relu par l'API au traitement.
     */
    public record AccountLinked(String userId) {}
}
