package com.freelancehub.support;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

/** Jetons locaux, signés comme le fait Next.js en développement ({@code src/lib/backend/token.ts}). */
public final class TestTokens {

    public static final String SECRET = "test-dev-token-secret-0123456789-abcdef";
    public static final String ISSUER = "freelance-hub-next-dev";
    public static final String AUDIENCE = "freelance-hub-api";
    /** Jeton de service de développement (ADR-0030, {@code serviceBearer()} de {@code src/lib/backend/service.ts}). */
    public static final String SERVICE_SUBJECT = "service:next";

    private TestTokens() {}

    public static String dev(String userId, int sessionVersion) {
        return sign(SECRET, ISSUER, AUDIENCE, userId, sessionVersion, Instant.now().plusSeconds(60));
    }

    /** Jeton de service local valide (60 s). */
    public static String devService() {
        return devService(SECRET, SERVICE_SUBJECT, true);
    }

    /** Jeton local portant le claim {@code svc} (sans {@code sv}) : sujet et valeur au choix, pour les cas de refus. */
    public static String devService(String secret, String subject, Object svc) {
        return signed(secret, new JWTClaimsSet.Builder().issuer(ISSUER).audience(AUDIENCE).subject(subject).claim("svc", svc)
                .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(60))).build());
    }

    /** Jeton local sans expiration (claim {@code exp} absent) : refusé depuis E8-SEC-08. */
    public static String devWithoutExpiry(String userId, int sessionVersion) {
        return signed(SECRET, new JWTClaimsSet.Builder().issuer(ISSUER).audience(AUDIENCE).subject(userId)
                .claim("sv", sessionVersion).issueTime(new Date()).build());
    }

    public static String sign(String secret, String issuer, String audience, String sub, int sv, Instant exp) {
        return signed(secret, new JWTClaimsSet.Builder().issuer(issuer).audience(audience).subject(sub)
                .claim("sv", sv).issueTime(new Date()).expirationTime(Date.from(exp)).build());
    }

    private static String signed(String secret, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
