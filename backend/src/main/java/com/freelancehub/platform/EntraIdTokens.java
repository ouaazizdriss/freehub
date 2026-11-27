package com.freelancehub.platform;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Vérification du jeton d'identité Entra de la connexion (ADR-0030), pour le module identity : signature par les clés
 * du tenant, émetteur, claim {@code tid}, audience = application web Next.js ({@code freelancehub.auth.entra.web-client-id}),
 * expiration et {@code oid} au format GUID. Les règles propres à la connexion (même {@code oid} que le jeton d'accès,
 * pas de claim {@code idp}) restent à identity.
 */
public interface EntraIdTokens {

    /**
     * @return les claims vérifiés du jeton
     * @throws org.springframework.security.oauth2.jwt.JwtException jeton invalide, expiré, d'un autre tenant ou d'une autre
     *         application, ou Entra non configuré
     */
    Jwt verify(String idToken);
}
