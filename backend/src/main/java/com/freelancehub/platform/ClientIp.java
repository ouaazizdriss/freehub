package com.freelancehub.platform;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Adresse IP du visiteur. Spring n'est joignable que par le serveur Next.js (réseau privé) : Next.js
 * transmet l'adresse du navigateur dans {@code X-Client-IP}. À défaut, l'adresse de la connexion.
 */
public final class ClientIp {

    private ClientIp() {}

    public static String of(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Client-IP");
        if (forwarded != null && !forwarded.isBlank() && forwarded.length() <= 64) return forwarded.trim();
        return request.getRemoteAddr();
    }
}
