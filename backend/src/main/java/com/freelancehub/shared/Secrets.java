package com.freelancehub.shared;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;

/** Règles communes sur les secrets (SEC-19) et comparaison à temps constant (invariant 5). */
public final class Secrets {

    public static final int MIN_LENGTH = 32;

    private Secrets() {}

    /** Anciens secrets valides : au moins 32 caractères, distincts du secret courant. */
    public static List<String> previous(String list, String current) {
        if (list == null) return List.of();
        return Arrays.stream(list.split(","))
                .map(String::trim)
                .filter(s -> s.length() >= MIN_LENGTH && !s.equals(current))
                .toList();
    }

    /** Comparaison à temps constant ; une longueur différente est un échec. */
    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
