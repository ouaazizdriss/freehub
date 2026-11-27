package com.freelancehub.timesheet;

import com.freelancehub.shared.Auditable;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.Map;

/** Événements du module timesheet ; chacun écrit la même ligne d'audit que Next.js (entité « Timesheet »). */
public final class TimesheetEvents {

    private TimesheetEvents() {}

    public record TimesheetCreated(String actorId, String timesheetId) implements Auditable {
        @Override
        public AuditEntry audit() {
            return AuditEntry.of(actorId, "Timesheet", timesheetId, "CREATE");
        }
    }

    /** Soumission : totaux et taux figés, statut d'origine (brouillon ou correction). */
    public record TimesheetSubmitted(String actorId, String timesheetId, String freelancerId, String purchaseOrderId,
                                     YearMonth month, int workHalfDays, int absenceHalfDays, int overtimeHours,
                                     int onCall, long amountCents, int dailyRateCents, int overtimeHourlyRateCents,
                                     int onCallRateCents, String fromStatus) implements Auditable {
        @Override
        public AuditEntry audit() {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("workHalfDays", workHalfDays);
            payload.put("absenceHalfDays", absenceHalfDays);
            payload.put("overtimeHours", overtimeHours);
            payload.put("onCall", onCall);
            payload.put("amountCents", amountCents);
            payload.put("dailyRateCents", dailyRateCents);
            payload.put("overtimeHourlyRateCents", overtimeHourlyRateCents);
            payload.put("onCallRateCents", onCallRateCents);
            payload.put("fromStatus", fromStatus);
            return new AuditEntry(actorId, "Timesheet", timesheetId, "SUBMIT", payload);
        }
    }

    public record TimesheetValidated(String actorId, String timesheetId, String freelancerId) implements Auditable {
        @Override
        public AuditEntry audit() {
            return AuditEntry.of(actorId, "Timesheet", timesheetId, "VALIDATE");
        }
    }

    public record TimesheetRejected(String actorId, String timesheetId, String freelancerId, String reason) implements Auditable {
        @Override
        public AuditEntry audit() {
            return new AuditEntry(actorId, "Timesheet", timesheetId, "REJECT", Map.of("reason", reason));
        }
    }
}
