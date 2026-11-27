package com.freelancehub.timesheet.internal.sealing;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Contenu couvert par l'empreinte d'un CRA : tout ce qui figure sur le document, sauf le statut (couvert
 * séparément par le HMAC). Portage de {@code canonicalContent()} de {@code src/lib/documents/content.ts} ;
 * l'ordre des clés et des champs fait partie du format.
 */
public record SealedContent(
        String id,
        String status,
        int year,
        int month1,
        String freelancerName,
        String company,
        String missionName,
        String poNumber,
        String currency,
        Rates rates,
        Totals totals,
        List<Day> days,
        String signatureKey,
        String signatureHash,
        Instant validatedAt,
        String validatedByName) {

    public record Rates(int dailyRateCents, int overtimeHourlyRateCents, int onCallRateCents) {}

    public record Totals(int workHalfDays, int absenceHalfDays, int overtimeHours, int onCall, long amountCents) {}

    /** {@code date} au format ISO {@code YYYY-MM-DD} ; {@code half} : null, "AM" ou "PM". */
    public record Day(String date, int workHalfDays, int absenceHalfDays, String half, int overtimeHours,
                      boolean onCall, String exceptionReason) {}

    /** {@code Date.prototype.toISOString()} : millisecondes toujours présentes, UTC. */
    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    public String canonicalJson() {
        StringBuilder out = new StringBuilder(512 + days.size() * 48);
        out.append("{\"id\":");
        JsonStringify.string(out, id);
        out.append(",\"period\":");
        JsonStringify.value(out, List.of(year, month1));
        field(out, "freelancer", freelancerName);
        field(out, "company", company);
        field(out, "mission", missionName);
        field(out, "po", poNumber);
        field(out, "currency", currency);
        field(out, "rates", List.of(rates.dailyRateCents(), rates.overtimeHourlyRateCents(), rates.onCallRateCents()));
        field(out, "totals", List.of(totals.workHalfDays(), totals.absenceHalfDays(), totals.overtimeHours(),
                totals.onCall(), totals.amountCents()));
        List<Object> dayRows = new ArrayList<>(days.size());
        for (Day d : days) {
            dayRows.add(nullableList(d.date(), d.workHalfDays(), d.absenceHalfDays(), d.half(), d.overtimeHours(),
                    d.onCall(), d.exceptionReason()));
        }
        field(out, "days", dayRows);
        field(out, "signature", nullableList(signatureKey, signatureHash));
        field(out, "validated", "VALIDATED".equals(status)
                ? nullableList(validatedAt == null ? null : ISO_MILLIS.format(validatedAt), validatedByName)
                : null);
        return out.append('}').toString();
    }

    private static void field(StringBuilder out, String key, Object value) {
        out.append(",\"").append(key).append("\":");
        JsonStringify.value(out, value);
    }

    /** {@code List.of} refuse les null ; JSON.stringify écrit {@code null} dans un tableau. */
    private static List<Object> nullableList(Object... values) {
        return java.util.Arrays.asList(values);
    }
}
