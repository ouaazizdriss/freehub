package com.freelancehub.platform.internal;

import com.freelancehub.platform.EntraIdTokens;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/**
 * Jetons Entra de la connexion (ADR-0030) : jeton d'accès délégué présenté en Bearer à
 * {@code POST /api/identity/sign-in/entra} (chaîne de sécurité dédiée), jeton d'identité transmis dans le corps et
 * vérifié par identity. Sans Entra ou sans application web configurée, tout est refusé.
 */
final class EntraTokens implements EntraIdTokens {

    private final JwtDecoder signInAccessTokens;
    private final JwtDecoder idTokens;

    EntraTokens(JwtDecoder signInAccessTokens, JwtDecoder idTokens) {
        this.signInAccessTokens = signInAccessTokens;
        this.idTokens = idTokens;
    }

    static EntraTokens disabled(String reason) {
        JwtDecoder refuse = token -> { throw new JwtException(reason); };
        return new EntraTokens(refuse, refuse);
    }

    JwtDecoder signInAccessTokens() {
        return signInAccessTokens;
    }

    @Override
    public Jwt verify(String idToken) {
        if (idToken == null || idToken.isBlank() || idToken.length() > MAX_LENGTH) throw new JwtException("Jeton d'identité absent ou trop long");
        return idTokens.decode(idToken);
    }

    /** Un jeton d'identité Entra fait 1 à 3 ko ; au-delà, refus avant tout décodage. */
    static final int MAX_LENGTH = 16_384;
}
