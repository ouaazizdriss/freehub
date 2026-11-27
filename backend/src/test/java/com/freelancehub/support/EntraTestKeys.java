package com.freelancehub.support;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Tenant Entra de test (ADR-0030) : clé RSA générée au chargement, publiée en JWKS par un serveur HTTP local
 * ({@code freelancehub.auth.entra.jwk-set-uri}, réservé aux tests) ; jetons v2 signés comme par Entra. Une seconde clé,
 * jamais publiée, signe les jetons contrefaits.
 */
public final class EntraTestKeys {

    public static final String TENANT = "11111111-2222-3333-4444-555555555555";
    public static final String OTHER_TENANT = "99999999-8888-7777-6666-555555555555";
    public static final String API = "api://freelance-hub-test";
    public static final String WEB_CLIENT = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    public static final String SERVICE_ROLE = "FreelanceHub.Service";

    private static final RSAKey KEY = generate("test-key");
    private static final RSAKey FOREIGN_KEY = generate("test-key");
    private static HttpServer server;

    private EntraTestKeys() {}

    public static String issuer(String tenant) {
        return "https://login.microsoftonline.com/" + tenant + "/v2.0";
    }

    /** Adresse du JWKS de test (serveur démarré au premier appel, arrêté avec la JVM). */
    public static synchronized String jwksUri() {
        if (server == null) {
            try {
                byte[] body = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/keys", exchange -> {
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                });
                server.start();
                Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/keys";
    }

    public static String newOid() {
        return UUID.randomUUID().toString();
    }

    /** Jeton d'accès délégué de l'API, demandé par l'application web pour l'utilisateur {@code oid}. */
    public static JWTClaimsSet.Builder accessToken(String oid) {
        return base(TENANT, API).claim("oid", oid).subject("sub-" + oid).claim("scp", "access_as_user")
                .claim("azp", WEB_CLIENT).claim("ver", "2.0");
    }

    /** Jeton d'identité émis pour l'application web. */
    public static JWTClaimsSet.Builder idToken(String oid, String email) {
        JWTClaimsSet.Builder b = base(TENANT, WEB_CLIENT).claim("oid", oid).subject("sub-" + oid).claim("ver", "2.0")
                .claim("name", "Utilisateur de test");
        return email == null ? b : b.claim("email", email);
    }

    /** Jeton d'application (client credentials) de l'application web, avec le rôle du canal service. */
    public static JWTClaimsSet.Builder serviceToken() {
        String sp = newOid();
        return base(TENANT, API).claim("oid", sp).subject(sp).claim("azp", WEB_CLIENT).claim("roles", List.of(SERVICE_ROLE))
                .claim("idtyp", "app").claim("ver", "2.0");
    }

    public static JWTClaimsSet.Builder base(String tenant, String audience) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder().issuer(issuer(tenant)).audience(audience).claim("tid", tenant)
                .issueTime(Date.from(now.minusSeconds(5))).notBeforeTime(Date.from(now.minusSeconds(5)))
                .expirationTime(Date.from(now.plusSeconds(3600)));
    }

    public static String sign(JWTClaimsSet.Builder claims) {
        return sign(KEY, claims.build());
    }

    /** Même identifiant de clé que la clé publiée, autre clé : signature invalide. */
    public static String forge(JWTClaimsSet.Builder claims) {
        return sign(FOREIGN_KEY, claims.build());
    }

    private static String sign(RSAKey key, JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).type(JOSEObjectType.JWT).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static RSAKey generate(String kid) {
        try {
            return new RSAKeyGenerator(2048).keyID(kid).generate();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
