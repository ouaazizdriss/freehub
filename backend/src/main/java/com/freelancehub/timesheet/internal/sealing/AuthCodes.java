package com.freelancehub.timesheet.internal.sealing;

import com.freelancehub.shared.Secrets;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Code d'authenticité d'un CRA : {@code CRA-<MMYY>-<PO>-<clé>} (portage de {@code auth-code.ts}).
 * <ul>
 *   <li>clé = HMAC-SHA256(secret, id | statut | empreinte du contenu), 10 caractères base32 Crockford (50 bits) ;</li>
 *   <li>le code change si le contenu OU le statut change ;</li>
 *   <li>la vérification recalcule le code depuis la base, avec le secret courant puis les anciens (SEC-19).</li>
 * </ul>
 */
public final class AuthCodes {

    public static final Pattern PATTERN = Pattern.compile("^CRA-\\d{4}-[0-9A-Z]{1,8}-[0-9A-Z]{10}$");
    private static final char[] ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    private static final Pattern NOT_ALNUM = Pattern.compile("[^0-9A-Za-z]");

    private AuthCodes() {}

    public record CodeInput(String id, String status, String contentHash, String poNumber, int year, int month1) {

        public static CodeInput of(SealedContent content) {
            return new CodeInput(content.id(), content.status(), sha256Hex(content.canonicalJson()),
                    content.poNumber(), content.year(), content.month1());
        }
    }

    public static String sha256Hex(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String compute(CodeInput input, String secret) {
        if (secret == null || secret.length() < Secrets.MIN_LENGTH)
            throw new IllegalArgumentException("Secret du code d'authenticité absent ou trop court (32 caractères minimum)");
        byte[] mac;
        try {
            Mac hmac = Mac.getInstance("HmacSHA256");
            hmac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac = hmac.doFinal((input.id() + "|" + input.status() + "|" + input.contentHash()).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
        String period = "%02d%02d".formatted(input.month1(), input.year() % 100);
        String digits = NOT_ALNUM.matcher(input.poNumber()).replaceAll("").toUpperCase(Locale.ROOT);
        String po = digits.isEmpty() ? "0000" : digits.substring(Math.max(0, digits.length() - 4));
        po = "0".repeat(Math.max(0, 4 - po.length())) + po;
        return "CRA-" + period + "-" + po + "-" + base32(mac, 10);
    }

    /** Le code correspond-il au contenu, avec l'un des secrets acceptés ? (temps constant, tous les secrets testés) */
    public static boolean isValid(CodeInput input, String code, List<String> secrets) {
        boolean valid = false;
        for (String secret : secrets) valid = Secrets.constantTimeEquals(compute(input, secret), code) | valid;
        return valid;
    }

    static String base32(byte[] bytes, int length) {
        StringBuilder out = new StringBuilder(length);
        int bits = 0;
        int value = 0;
        for (byte b : bytes) {
            value = (value << 8) | (b & 0xFF);
            bits += 8;
            while (bits >= 5 && out.length() < length) {
                out.append(ALPHABET[(value >>> (bits - 5)) & 31]);
                bits -= 5;
            }
            if (out.length() >= length) break;
        }
        return out.toString();
    }
}
