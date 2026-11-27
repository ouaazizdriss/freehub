package com.freelancehub.notification.internal;

import com.freelancehub.shared.EmailMask;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Adresses e-mail masquées dans les journaux (invariant 10), comme {@code maskEmail()} de {@code security-log.ts}. */
final class Masking {

    private static final Pattern EMAIL = Pattern.compile("[^\\s@<>()\\[\\],;:\"']+@[^\\s@<>()\\[\\],;:\"']+");

    private Masking() {}

    /** {@code c***@exemple.com} ; sans domaine : {@code ***} ; vide : {@code —} (règle commune {@link EmailMask}). */
    static String email(String email) {
        return EmailMask.mask(email);
    }

    /** Masque toute adresse contenue dans un texte destiné aux journaux (objet, réponse d'un serveur SMTP). */
    static String emailsIn(String text) {
        if (text == null) return "";
        Matcher m = EMAIL.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(email(m.group())));
        m.appendTail(out);
        return out.toString();
    }
}
