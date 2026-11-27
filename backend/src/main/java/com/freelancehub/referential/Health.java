package com.freelancehub.referential;

import com.freelancehub.calendar.BusinessCalendar;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Règles pures du référentiel et du pilotage (portage de {@code src/lib/domain/alerts.ts}). */
public final class Health {

    public static final int ENDING_SOON_DAYS = 30;
    public static final int DOCUMENT_EXPIRING_DAYS = 30;
    public static final double PO_TIGHT_RATIO = 0.85;
    public static final List<String> REQUIRED_DOCUMENTS = List.of("URSSAF", "INSURANCE", "KBIS");

    private Health() {}

    public record DocumentInput(String kind, LocalDate expiresAt) {}

    /** Part consommée du BC ({@code poHealth().ratio}) : infinie si le budget est nul et déjà entamé. */
    public static double poRatio(int budgetHalfDays, int consumedHalfDays) {
        return budgetHalfDays > 0 ? (double) consumedHalfDays / budgetHalfDays
                : consumedHalfDays > 0 ? Double.POSITIVE_INFINITY : 0;
    }

    /** "ok" | "tight" | "exceeded" */
    public static String poLevel(int budgetHalfDays, int consumedHalfDays) {
        double ratio = poRatio(budgetHalfDays, consumedHalfDays);
        return consumedHalfDays > budgetHalfDays ? "exceeded" : ratio >= PO_TIGHT_RATIO ? "tight" : "ok";
    }

    /** État de chaque pièce obligatoire : "missing" | "expired" | "expiring" | "ok" (la plus récente fait foi). */
    public static Map<String, String> documentStates(List<DocumentInput> docs, LocalDate today) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String kind : REQUIRED_DOCUMENTS) {
            List<DocumentInput> ofKind = docs.stream().filter(d -> kind.equals(d.kind())).toList();
            if (ofKind.isEmpty()) {
                result.put(kind, "missing");
            } else if (ofKind.stream().anyMatch(d -> d.expiresAt() == null)) {
                result.put(kind, "ok");
            } else {
                LocalDate latest = ofKind.stream().map(DocumentInput::expiresAt).max(LocalDate::compareTo).orElseThrow();
                long left = BusinessCalendar.daysBetween(today, latest);
                result.put(kind, left < 0 ? "expired" : left <= DOCUMENT_EXPIRING_DAYS ? "expiring" : "ok");
            }
        }
        return result;
    }

    public static boolean documentsOk(Map<String, String> states) {
        return states.values().stream().allMatch(s -> s.equals("ok") || s.equals("expiring"));
    }

    /** Statut le plus grave : "DOCS_KO" | "ENDING" | "PO_TIGHT" | "ACTIVE" | "INACTIVE". */
    public static String freelancerStatus(LocalDate contractEnd, String poLevel, Map<String, String> docs, LocalDate today) {
        if (contractEnd == null || contractEnd.isBefore(today)) return "INACTIVE";
        if (!documentsOk(docs)) return "DOCS_KO";
        if (BusinessCalendar.daysBetween(today, contractEnd) <= ENDING_SOON_DAYS) return "ENDING";
        if (poLevel != null && !poLevel.equals("ok")) return "PO_TIGHT";
        return "ACTIVE";
    }
}
