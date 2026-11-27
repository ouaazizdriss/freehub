package com.freelancehub.gdpr.internal;

import com.freelancehub.absence.Absences;
import com.freelancehub.audit.AuditTrail;
import com.freelancehub.compliance.ComplianceRecords;
import com.freelancehub.gdpr.GdprEvents.PersonalDataExported;
import com.freelancehub.identity.Accounts;
import com.freelancehub.notification.ReminderHistory;
import com.freelancehub.referential.Referential;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.timesheet.Timesheets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Export des données personnelles d'un freelance (droit d'accès et portabilité, RGPD art. 15 et 20), portage de
 * {@code src/app/api/rgpd/export/route.ts} : mêmes champs, dans le même ordre, mêmes formats de date, même ligne de
 * journal {@code RGPD_EXPORT}. Chaque module fournit sa part par son API ; gdpr ne lit aucune table. Les fichiers des
 * pièces ne sont pas inclus (téléchargeables séparément) ; la signature l'est, en PNG base64. Le journal contient les
 * actions de la personne (avec leurs détails) et celles de tiers sur ses objets, sans l'identité de ces tiers.
 */
@Service
class PersonalDataExport {

    record Export(String freelancerName, String json) {}

    private final Referential referential;
    private final Accounts accounts;
    private final Timesheets timesheets;
    private final Absences absences;
    private final ComplianceRecords compliance;
    private final AuditTrail audit;
    private final ReminderHistory reminders;
    private final JsonMapper json;
    private final ApplicationEventPublisher events;

    PersonalDataExport(Referential referential, Accounts accounts, Timesheets timesheets, Absences absences,
                       ComplianceRecords compliance, AuditTrail audit, ReminderHistory reminders, JsonMapper json,
                       ApplicationEventPublisher events) {
        this.referential = referential;
        this.accounts = accounts;
        this.timesheets = timesheets;
        this.absences = absences;
        this.compliance = compliance;
        this.audit = audit;
        this.reminders = reminders;
        this.json = json;
        this.events = events;
    }

    /** Export de la fiche {@code freelancerId} (le freelance lui-même, ou l'Admin) ; vide si elle n'existe pas. */
    @Transactional
    Optional<Export> export(String freelancerId) {
        CurrentUser user = CurrentUser.get().requirePersonalDataOf(freelancerId, null);
        if (freelancerId == null || freelancerId.isEmpty()) return Optional.empty();
        Optional<Referential.PersonalData> found = referential.personalData(freelancerId);
        if (found.isEmpty()) return Optional.empty();
        Referential.PersonalData f = found.get();
        Accounts.PersonalData account = accounts.personalData(f.userId()).orElseThrow(ApiException.NotFound::new);
        List<Timesheets.PersonalData> sheets = timesheets.personalData(f.id());
        List<Absences.PersonalData> absenceList = absences.personalData(f.id());
        ComplianceRecords.PersonalData files = compliance.personalData(f.id());

        // Objets dont la personne est le sujet : décisions et actions de tiers sur sa fiche, ses CRA, absences, pièces.
        List<String> subjectIds = new ArrayList<>();
        subjectIds.add(f.id());
        sheets.forEach(t -> subjectIds.add(t.id()));
        absenceList.forEach(a -> subjectIds.add(a.id()));
        files.documents().forEach(d -> subjectIds.add(d.id()));
        List<AuditTrail.Entry> trail = audit.personalTrail(f.userId(), subjectIds);
        List<ReminderHistory.Reminder> reminderList = reminders.personalData(f.id());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", f.id());
        data.put("jobTitle", f.jobTitle());
        data.put("company", f.company());
        data.put("siret", f.siret());
        data.put("createdAt", JsJson.iso(f.createdAt()));
        data.put("user", object("name", account.name(), "email", account.email(), "role", account.role().name(),
                "active", account.active(), "createdAt", JsJson.iso(account.createdAt())));
        data.put("contracts", f.contracts().stream().map(c -> object("startDate", JsJson.iso(c.startDate()),
                "endDate", JsJson.iso(c.endDate()), "dailyRateCents", c.dailyRateCents(),
                "overtimeHourlyRateCents", c.overtimeHourlyRateCents(), "onCallRateCents", c.onCallRateCents(),
                "currency", c.currency(), "mission", object("name", c.missionName()))).toList());
        data.put("timesheets", sheets.stream().map(PersonalDataExport::timesheet).toList());
        data.put("absences", absenceList.stream().map(a -> object("kind", a.kind(), "startDate", JsJson.iso(a.startDate()),
                "endDate", JsJson.iso(a.endDate()), "comment", a.comment(), "createdAt", JsJson.iso(a.createdAt()))).toList());
        data.put("documents", files.documents().stream().map(d -> object("kind", d.kind(), "expiresAt", JsJson.iso(d.expiresAt()),
                "fileName", d.fileName(), "uploadedAt", JsJson.iso(d.uploadedAt()))).toList());
        ComplianceRecords.SignatureImage signature = files.signature();
        data.put("signature", signature == null ? null : object("uploadedAt", JsJson.iso(signature.uploadedAt()),
                "imagePngBase64", signature.png() == null ? null : Base64.getEncoder().encodeToString(signature.png())));
        // L'identité des tiers n'est pas exportée : seulement le fait que l'action vient d'un tiers.
        data.put("auditTrail", trail.stream().map(e -> object("createdAt", JsJson.iso(e.createdAt()), "entity", e.entity(),
                "entityId", e.entityId(), "action", e.action(), "payload", payload(e.payload()),
                "byYou", f.userId().equals(e.actorId()))).toList());
        data.put("reminders", reminderList.stream().map(r -> object("month", JsJson.iso(r.month()), "kind", r.kind(),
                "sentAt", JsJson.iso(r.sentAt()))).toList());

        events.publishEvent(new PersonalDataExported(user.id(), f.id()));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("exportedAt", JsJson.iso(Instant.now()));
        body.put("generator", "Freelance Hub");
        body.put("data", data);
        return Optional.of(new Export(account.name(), JsJson.stringify(body)));
    }

    private static Map<String, Object> timesheet(Timesheets.PersonalData t) {
        Map<String, Object> m = object("month", JsJson.iso(t.month()), "status", t.status(),
                "dailyRateCents", t.dailyRateCents(), "overtimeHourlyRateCents", t.overtimeHourlyRateCents(),
                "onCallRateCents", t.onCallRateCents(), "totalAbsenceHalfDays", t.totalAbsenceHalfDays(),
                "submittedAt", JsJson.iso(t.submittedAt()), "validatedAt", JsJson.iso(t.validatedAt()),
                "rejectionReason", t.rejectionReason(), "totalWorkHalfDays", t.totalWorkHalfDays(),
                "totalOvertimeHours", t.totalOvertimeHours(), "totalOnCall", t.totalOnCall(),
                "totalAmountCents", t.totalAmountCents(), "authCode", t.authCode());
        m.put("purchaseOrder", object("number", t.purchaseOrderNumber()));
        m.put("days", t.days().stream().map(d -> object("date", JsJson.iso(d.date()), "workHalfDays", d.workHalfDays(),
                "absenceHalfDays", d.absenceHalfDays(), "half", d.half(), "overtimeHours", d.overtimeHours(),
                "onCall", d.onCall(), "comment", d.comment(), "exceptionReason", d.exceptionReason())).toList());
        return m;
    }

    /** Détails jsonb, relus comme JSON.parse (ordre des clés conservé). */
    private Object payload(String raw) {
        return raw == null ? null : json.readValue(raw, Object.class);
    }

    /** Objet JSON ordonné : clés et valeurs alternées. */
    private static Map<String, Object> object(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) m.put((String) keyValues[i], keyValues[i + 1]);
        return m;
    }
}
