package com.freelancehub.timesheet.internal.sealing;

import java.util.List;

/**
 * Sérialisation identique à {@code JSON.stringify} d'ECMAScript 2019+ pour les seules valeurs du contenu
 * scellé (null, booléen, entier, chaîne, tableau). Le contenu canonique est haché : un seul octet de
 * différence avec l'implémentation TypeScript invaliderait tous les codes déjà émis. Pas de Jackson ici :
 * ses règles d'échappement (hexadécimal en majuscules, notamment) diffèrent.
 */
final class JsonStringify {

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private JsonStringify() {}

    static void value(StringBuilder out, Object v) {
        switch (v) {
            case null -> out.append("null");
            case Boolean b -> out.append(b);
            case Integer i -> out.append(i);
            case Long l -> out.append(l);
            case String s -> string(out, s);
            case List<?> list -> {
                out.append('[');
                for (int i = 0; i < list.size(); i++) {
                    if (i > 0) out.append(',');
                    value(out, list.get(i));
                }
                out.append(']');
            }
            default -> throw new IllegalArgumentException("Type non pris en charge : " + v.getClass());
        }
    }

    /** QuoteJSONString (ECMA-262 §25.5.2.3), y compris l'échappement des surrogates isolés. */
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
                        if (i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                            out.append(c).append(s.charAt(++i));
                        } else unicodeEscape(out, c);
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
