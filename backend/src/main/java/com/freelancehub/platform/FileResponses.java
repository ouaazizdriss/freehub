package com.freelancehub.platform;

import java.text.Normalizer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Réponses fichier (invariant 12, port de {@code fileResponse()} et {@code fileName()}) : type explicite,
 * {@code Content-Disposition}, {@code private, no-store}, {@code nosniff}.
 */
public final class FileResponses {

    private FileResponses() {}

    /** Nom de fichier ASCII sûr pour Content-Disposition. */
    public static String fileName(String... parts) {
        String joined = String.join("-", parts);
        String ascii = Normalizer.normalize(joined, Normalizer.Form.NFD).replaceAll("[\\u0300-\\u036f]", "");
        return ascii.replaceAll("[^A-Za-z0-9._-]+", "-").replaceAll("-+", "-").replaceAll("^-|-$", "");
    }

    public static ResponseEntity<byte[]> of(byte[] body, String type, String name, String disposition) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(type))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition + "; filename=\"" + name + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .body(body);
    }

    /** Pièce déposée par un utilisateur : toujours en pièce jointe, jamais rendue dans l'origine de l'application. */
    public static ResponseEntity<byte[]> untrusted(byte[] body, String type, String name) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(type))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(body);
    }

}
