package com.freelancehub.gdpr.internal;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * Sérialisation identique à {@code JSON.stringify(valeur, null, 2)} d'ECMAScript pour les valeurs de l'export RGPD :
 * objets ordonnés ({@link Map}), tableaux, chaînes, booléens, nombres, {@code null}. Les dates prennent la forme de
 * {@code Date.prototype.toJSON} (une colonne {@code date} est un minuit UTC, comme Prisma la renvoie).
 */
final class JsJson {

    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final DateTimeFormatter ISO =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);
    /** Au-delà, un entier JSON perd sa précision en JavaScript (nombre flottant). */
    private static final BigInteger SAFE = BigInteger.valueOf(9_007_199_254_740_991L);

    private JsJson() {}

    /** {@code Date.prototype.toISOString}. */
    static String iso(Instant instant) {
        return instant == null ? null : ISO.format(instant);
    }

    /** Colonne {@code date} lue par Prisma : minuit UTC. */
    static String iso(LocalDate date) {
        return date == null ? null : iso(date.atStartOfDay(ZoneOffset.UTC).toInstant());
    }

    static String stringify(Object value) {
        StringBuilder out = new StringBuilder();
        write(out, value, "");
        return out.toString();
    }

    private static void write(StringBuilder out, Object v, String indent) {
        switch (v) {
            case null -> out.append("null");
            case Boolean b -> out.append(b);
            case String s -> string(out, s);
            case Integer i -> out.append(i);
            case Long l -> number(out, BigInteger.valueOf(l));
            case BigInteger b -> number(out, b);
            case Number n -> number(out, n.doubleValue());
            case Map<?, ?> map -> {
                if (map.isEmpty()) {
                    out.append("{}");
                    return;
                }
                String inner = indent + "  ";
                out.append("{\n");
                boolean first = true;
                for (Map.Entry<?, ?> e : map.entrySet()) {
                    if (!first) out.append(",\n");
                    first = false;
                    out.append(inner);
                    string(out, String.valueOf(e.getKey()));
                    out.append(": ");
                    write(out, e.getValue(), inner);
                }
                out.append('\n').append(indent).append('}');
            }
            case List<?> list -> {
                if (list.isEmpty()) {
                    out.append("[]");
                    return;
                }
                String inner = indent + "  ";
                out.append("[\n");
                for (int i = 0; i < list.size(); i++) {
                    if (i > 0) out.append(",\n");
                    out.append(inner);
                    write(out, list.get(i), inner);
                }
                out.append('\n').append(indent).append(']');
            }
            default -> throw new IllegalArgumentException("Type non pris en charge : " + v.getClass());
        }
    }

    /** Entier : exact dans l'intervalle sûr de JavaScript, sinon comme le nombre flottant que lirait JSON.parse. */
    private static void number(StringBuilder out, BigInteger b) {
        if (b.abs().compareTo(SAFE) <= 0) out.append(b);
        else number(out, b.doubleValue());
    }

    /** {@code Number::toString} (ECMA-262 § 6.1.6.1.20) ; NaN et infinis s'écrivent {@code null} en JSON. */
    static void number(StringBuilder out, double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            out.append("null");
            return;
        }
        if (d == 0) {
            out.append('0');
            return;
        }
        if (d < 0) out.append('-');
        // Plus courte représentation décimale (Double.toString depuis le JDK 19), en chiffres et exposant.
        BigDecimal exact = new BigDecimal(Double.toString(Math.abs(d))).stripTrailingZeros();
        String digits = exact.unscaledValue().toString();
        int k = digits.length();
        int n = k - exact.scale();
        if (k <= n && n <= 21) {
            out.append(digits).append("0".repeat(n - k));
        } else if (0 < n && n <= 21) {
            out.append(digits, 0, n).append('.').append(digits, n, k);
        } else if (-6 < n && n <= 0) {
            out.append("0.").append("0".repeat(-n)).append(digits);
        } else {
            out.append(digits.charAt(0));
            if (k > 1) out.append('.').append(digits, 1, k);
            out.append('e').append(n - 1 >= 0 ? "+" : "-").append(Math.abs(n - 1));
        }
    }

    /** QuoteJSONString (ECMA-262 § 25.5.2.3), surrogates isolés compris. */
    static void string(StringBuilder out, String s) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) unicodeEscape(out, c);
                    else if (Character.isHighSurrogate(c)) {
                        if (i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) out.append(c).append(s.charAt(++i));
                        else unicodeEscape(out, c);
                    } else if (Character.isLowSurrogate(c)) unicodeEscape(out, c);
                    else out.append(c);
                }
            }
        }
        out.append('"');
    }

    private static void unicodeEscape(StringBuilder out, char c) {
        out.append("\\u").append(HEX[(c >> 12) & 0xF]).append(HEX[(c >> 8) & 0xF]).append(HEX[(c >> 4) & 0xF]).append(HEX[c & 0xF]);
    }
}
