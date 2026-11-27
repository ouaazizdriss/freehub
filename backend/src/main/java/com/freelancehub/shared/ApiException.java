package com.freelancehub.shared;

import java.util.List;
import java.util.Map;

/**
 * Erreurs d'API, traduites en {@code application/problem+json} (RFC 9457) par la plateforme
 * (contrat 2.4, § 4.2). Les messages sont en français et ne contiennent aucune donnée interne.
 */
public abstract sealed class ApiException extends RuntimeException {

    private final int status;
    private final String type;
    private final String title;

    protected ApiException(int status, String type, String title, String detail) {
        super(detail == null ? title : detail);
        this.status = status;
        this.type = type;
        this.title = title;
    }

    public int status() { return status; }
    public String type() { return type; }
    public String title() { return title; }
    public Map<String, Object> extensions() { return Map.of(); }

    public record FieldError(String pointer, String message) {}

    public static final class Validation extends ApiException {
        private final List<FieldError> errors;

        public Validation(String detail, List<FieldError> errors) {
            super(400, "/problems/validation", "Entrée invalide", detail);
            this.errors = List.copyOf(errors);
        }

        public Validation(String detail) {
            this(detail, List.of());
        }

        public List<FieldError> errors() { return errors; }

        @Override
        public Map<String, Object> extensions() {
            return errors.isEmpty() ? Map.of() : Map.of("errors", errors);
        }
    }

    /**
     * Contrôles du CRA non satisfaits (écriture d'un brouillon ou soumission) : liste de codes (contrat 2.4,
     * équivalent du résultat {@code INVALID} de Next.js). Chaque problème : {@code code}, {@code date}, {@code count}.
     */
    public static final class TimesheetInvalid extends ApiException {
        private final List<Map<String, Object>> issues;

        public TimesheetInvalid(List<Map<String, Object>> issues) {
            super(400, "/problems/timesheet-invalid", "CRA incomplet ou incohérent", "Le CRA ne respecte pas les règles de saisie.");
            this.issues = List.copyOf(issues);
        }

        @Override
        public Map<String, Object> extensions() {
            return Map.of("issues", issues);
        }
    }

    public static final class Unauthenticated extends ApiException {
        public Unauthenticated() { super(401, "/problems/unauthenticated", "Authentification requise", null); }
    }

    public static final class Forbidden extends ApiException {
        public Forbidden() { super(403, "/problems/forbidden", "Accès refusé", null); }
    }

    /**
     * Connexion refusée par identity (ADR-0030) : l'événement {@code LOGIN_DENIED} est déjà journalisé, l'appelant ne le
     * journalise pas une seconde fois. Distinct de {@link Forbidden} : pas d'événement {@code ACCESS_DENIED} en plus.
     */
    public static final class SignInDenied extends ApiException {
        public SignInDenied() {
            super(403, "/problems/sign-in-denied", "Connexion refusée", "Compte non autorisé sur Freelance Hub.");
        }
    }

    /** Inexistant ou hors périmètre : même réponse (pas de fuite d'existence). */
    public static final class NotFound extends ApiException {
        public NotFound() { super(404, "/problems/not-found", "Introuvable", null); }
    }

    public static final class Locked extends ApiException {
        public Locked(String detail) { super(409, "/problems/timesheet-locked", "CRA verrouillé", detail); }
    }

    public static final class Conflict extends ApiException {
        public Conflict(String detail) { super(409, "/problems/conflict", "Conflit", detail); }
    }

    public static final class VersionMismatch extends ApiException {
        public VersionMismatch() {
            super(412, "/problems/version-mismatch", "Version périmée",
                    "Le CRA a été modifié entre-temps : rechargez la page.");
        }
    }

    public static final class PreconditionRequired extends ApiException {
        public PreconditionRequired() {
            super(428, "/problems/precondition-required", "En-tête If-Match obligatoire", null);
        }
    }

    public static final class RateLimited extends ApiException {
        public RateLimited() {
            super(429, "/problems/rate-limited", "Trop de requêtes", "Trop de requêtes : réessayez dans quelques minutes.");
        }
    }

    /**
     * Capacité du serveur momentanément atteinte (traitements coûteux en mémoire bornés, E8-SEC-05) : 503 avec
     * {@code Retry-After}, à réessayer dans quelques secondes. Distinct de {@link RateLimited} (quota de l'appelant).
     */
    public static final class Busy extends ApiException {
        public Busy(String detail) {
            super(503, "/problems/busy", "Service occupé", detail);
        }
    }
}
