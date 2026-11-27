package com.freelancehub.shared;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Validation d'entrée accumulant les erreurs par champ (équivalent des schémas Zod de Next.js, mêmes messages).
 * {@link #throwIfAny()} lève {@code ApiException.Validation} avec « Vérifiez les champs signalés. ».
 */
public final class Checks {

    private final List<ApiException.FieldError> errors = new ArrayList<>();

    public Checks require(boolean ok, String field, String message) {
        if (!ok && errors.stream().noneMatch(e -> e.pointer().equals("/" + field))) {
            errors.add(new ApiException.FieldError("/" + field, message));
        }
        return this;
    }

    public boolean has(String field) {
        return errors.stream().anyMatch(e -> e.pointer().equals("/" + field));
    }

    /** Date calendaire stricte AAAA-MM-JJ, null si invalide (erreur « Date invalide » enregistrée). */
    public LocalDate date(String value, String field) {
        LocalDate d = parseDate(value);
        require(d != null, field, "Date invalide");
        return d;
    }

    public static LocalDate parseDate(String value) {
        if (value == null || !value.matches("^\\d{4}-\\d{2}-\\d{2}$")) return null;
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * Mois strict AAAA-MM (01 à 12), {@code null} si invalide. {@code YearMonth.parse} admet aussi les années signées
     * ou à plus de 4 chiffres ({@code +999999999-12}), hors de la plage des dates de PostgreSQL : la requête échouait
     * en 500, trace et SQL au journal (E8-SEC-13). Le format est donc vérifié avant toute conversion.
     */
    public static YearMonth parseMonth(String value) {
        if (value == null || !value.matches("^\\d{4}-(0[1-9]|1[0-2])$")) return null;
        return YearMonth.parse(value);
    }

    public static String trim(String v) {
        return v == null ? "" : v.trim();
    }

    /** Chaîne vide → null (champs facultatifs). */
    public static String optional(String v) {
        String t = trim(v);
        return t.isEmpty() ? null : t;
    }

    public void throwIfAny() {
        if (!errors.isEmpty()) throw new ApiException.Validation("Vérifiez les champs signalés.", errors);
    }

    /** Erreur métier rattachée à un champ (message général + message du champ). */
    public static ApiException.Validation fieldProblem(String message, String field, String fieldMessage) {
        return new ApiException.Validation(message, List.of(new ApiException.FieldError("/" + field, fieldMessage)));
    }
}
