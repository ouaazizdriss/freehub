package com.freelancehub.documents.internal;

import java.text.Normalizer;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Set;

/**
 * Formats français identiques à {@code Intl} (fr-FR) côté Next.js : nombres et montants (espace fine insécable
 * comme séparateur de milliers, espace insécable avant le symbole), mois, date et heure du tampon.
 */
final class Fr {

    static final char NNBSP = ' ';
    static final char NBSP = ' ';
    private static final String[] MONTHS = {"janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août",
            "septembre", "octobre", "novembre", "décembre"};
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.of("Africa/Casablanca"));

    private Fr() {}

    /** "octobre 2026" */
    static String month(int year, int month1) {
        return MONTHS[month1 - 1] + " " + year;
    }

    /** Demi-journées → jours : 41 → "20,5", 40 → "20". */
    static String days(int halfDays) {
        return group(halfDays / 2) + (halfDays % 2 == 0 ? "" : ",5");
    }

    /** 1100500 → "11 005 €" ; centimes affichés seulement s'ils ne sont pas nuls ; autre devise : son code. */
    static String money(long cents, String currency) {
        long abs = Math.abs(cents);
        String s = (cents < 0 ? "-" : "") + group(abs / 100) + (abs % 100 == 0 ? "" : "," + String.format("%02d", abs % 100));
        return s + NBSP + ("EUR".equals(currency) ? "€" : currency);
    }

    /** Date et heure courtes (fuseau Africa/Casablanca, comme le PDF Next.js). */
    static String stamp(Instant at) {
        return STAMP.format(at);
    }

    private static String group(long n) {
        String digits = Long.toString(n);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0) out.append(NNBSP);
            out.append(digits.charAt(i));
        }
        return out.toString();
    }

    // ---------- Texte imprimable avec les polices PDF standard (WinAnsi), port de t() de pdf.ts ----------

    private static final Set<Integer> WIN_ANSI_EXTRA = "€‚ƒ„…†‡ˆ‰Š‹ŒŽ‘’“”•–—˜™š›œžŸ".codePoints().boxed()
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final Map<Integer, String> FALLBACK = Map.of('Ł' + 0, "L", 'ł' + 0, "l", 'Đ' + 0, "D", 'đ' + 0, "d",
            'ı' + 0, "i", 'Ø' + 0, "O", 'ø' + 0, "o", 'ß' + 0, "ss");

    /** Caractères hors WinAnsi translittérés (Łukasz → Lukasz) ou remplacés par « ? ». */
    static String t(String input) {
        if (input == null) return "";
        StringBuilder out = new StringBuilder();
        input.replace(NNBSP, NBSP).codePoints().forEach(cp -> {
            if (cp <= 0xff || WIN_ANSI_EXTRA.contains(cp)) out.appendCodePoint(cp);
            else if (FALLBACK.containsKey(cp)) out.append(FALLBACK.get(cp));
            else {
                String base = Normalizer.normalize(new String(Character.toChars(cp)), Normalizer.Form.NFD)
                        .replaceAll("[\\u0300-\\u036f]", "");
                out.append(!base.isEmpty() && base.codePoints().allMatch(c -> c <= 0xff) ? base : "?");
            }
        });
        return out.toString();
    }

    /** Neutralise une chaîne destinée à une cellule de tableur (invariant 7, port de safeCell()). */
    static String safeCell(String value) {
        if (value == null) return "";
        return value.matches("(?s)^[=+\\-@\\t\\r].*") ? "'" + value : value;
    }
}
