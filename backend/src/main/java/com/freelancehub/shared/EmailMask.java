package com.freelancehub.shared;

/**
 * Adresse e-mail masquée pour les journaux et les événements de sécurité (invariant 10), identique à {@code maskEmail()}
 * de {@code src/lib/security-log.ts} : {@code c***@exemple.com} ; sans domaine : {@code ***} ; absente : {@code —}.
 * Vérifié contre les cas produits par le code TypeScript ({@code MailTemplatesGoldenTest}).
 */
public final class EmailMask {

    private EmailMask() {}

    public static String mask(String email) {
        if (email == null || email.isEmpty()) return "—";
        String[] parts = email.split("@", -1);
        String local = parts[0];
        String domain = parts.length > 1 ? parts[1] : "";
        return domain.isEmpty() ? "***" : (local.isEmpty() ? "" : local.substring(0, 1)) + "***@" + domain;
    }
}
