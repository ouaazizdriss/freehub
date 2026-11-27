package com.freelancehub.documents;

import com.freelancehub.shared.Auditable;
import java.util.Map;

/** Événements du module documents : mêmes lignes de journal que Next.js ({@code logDownload()}, export mensuel). */
public final class DocumentEvents {

    private DocumentEvents() {}

    /** {@code format} : "PDF" ou "XLSX". */
    public record DocumentDownloaded(String actorId, String timesheetId, String format) implements Auditable {
        @Override
        public AuditEntry audit() {
            return AuditEntry.of(actorId, "Timesheet", timesheetId, format + "_DOWNLOAD");
        }
    }

    /** Export mensuel multi-CRA ({@code month} = AAAA-MM). */
    public record MonthlyExported(String actorId, String month, int count) implements Auditable {
        @Override
        public AuditEntry audit() {
            return new AuditEntry(actorId, "Export", month, "MONTHLY_XLSX", Map.of("count", count));
        }
    }
}
