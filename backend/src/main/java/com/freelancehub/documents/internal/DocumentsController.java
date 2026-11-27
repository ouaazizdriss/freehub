package com.freelancehub.documents.internal;

import com.freelancehub.documents.DocumentEvents.DocumentDownloaded;
import com.freelancehub.documents.DocumentEvents.MonthlyExported;
import com.freelancehub.platform.ClientIp;
import com.freelancehub.platform.FileResponses;
import com.freelancehub.platform.RateLimits;
import com.freelancehub.platform.RateLimits.Limit;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Role;
import com.freelancehub.timesheet.SealedDocument;
import com.freelancehub.timesheet.SealedTimesheets;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Documents des CRA (contrat 2.4 § 3.2) : PDF, Excel, export mensuel, vérification publique d'un code.
 * Périmètre appliqué par {@link SealedTimesheets} (hors périmètre = 404) ; limites de débit identiques à Next.js.
 */
@RestController
class DocumentsController {

    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final SealedTimesheets sealed;
    private final TimesheetPdf pdf;
    private final RateLimits limits;
    private final ApplicationEventPublisher events;

    DocumentsController(SealedTimesheets sealed, TimesheetPdf pdf, RateLimits limits, ApplicationEventPublisher events) {
        this.sealed = sealed;
        this.pdf = pdf;
        this.limits = limits;
        this.events = events;
    }

    private static String baseName(SealedDocument doc) {
        return FileResponses.fileName("CRA", String.format("%d-%02d", doc.year(), doc.month1()), doc.freelancerName());
    }

    /** PDF officiel (aperçu {@code inline} ; {@code ?download} pour un téléchargement). */
    @GetMapping("/api/documents/timesheets/{id}.pdf")
    ResponseEntity<byte[]> pdf(@PathVariable String id, HttpServletRequest request) {
        CurrentUser user = CurrentUser.get();
        limits.check(Limit.PDF, user.id());
        SealedDocument doc = sealed.load(user, id).orElseThrow(ApiException.NotFound::new);
        byte[] body = pdf.render(doc);
        events.publishEvent(new DocumentDownloaded(user.id(), doc.id(), "PDF"));
        return FileResponses.of(body, "application/pdf", baseName(doc) + ".pdf", wantsDownload(request) ? "attachment" : "inline");
    }

    /** {@code ?download}, avec ou sans valeur. */
    static boolean wantsDownload(HttpServletRequest request) {
        if (request.getParameterMap().containsKey("download")) return true;
        String q = request.getQueryString();
        return q != null && java.util.Arrays.stream(q.split("&")).anyMatch(p -> p.equals("download") || p.startsWith("download="));
    }

    @GetMapping("/api/documents/timesheets/{id}.xlsx")
    ResponseEntity<byte[]> xlsx(@PathVariable String id) {
        CurrentUser user = CurrentUser.get();
        limits.check(Limit.XLSX, user.id());
        SealedDocument doc = sealed.load(user, id).orElseThrow(ApiException.NotFound::new);
        byte[] body = Workbooks.timesheet(doc);
        events.publishEvent(new DocumentDownloaded(user.id(), doc.id(), "XLSX"));
        return FileResponses.of(body, XLSX, baseName(doc) + ".xlsx", "attachment");
    }

    /** Export mensuel multi-freelances (CRA soumis et validés), dans le périmètre de l'utilisateur. */
    @GetMapping("/api/documents/monthly")
    ResponseEntity<byte[]> monthly(@RequestParam(required = false) String month) {
        CurrentUser user = CurrentUser.get().require(Role.MANAGER, Role.ADMIN, Role.FINANCE);
        limits.check(Limit.MONTHLY_EXPORT, user.id());
        if (month == null || !month.matches("^\\d{4}-(0[1-9]|1[0-2])$"))
            throw new ApiException.Validation("Paramètre mois=AAAA-MM attendu");
        YearMonth ym = YearMonth.parse(month);
        List<SealedDocument> docs = sealed.month(user, ym);
        byte[] body = Workbooks.monthly(docs);
        events.publishEvent(new MonthlyExported(user.id(), month, docs.size()));
        return FileResponses.of(body, XLSX, FileResponses.fileName("CRA", month.substring(0, 4), month.substring(5), "export") + ".xlsx",
                "attachment");
    }

    /** Résultat public d'une vérification : uniquement les champs déjà affichés par la page /verify. */
    record VerifyResult(String kind, boolean intact, String code, String status, String freelancerName, String missionName,
                        String poNumber, int year, int month1, int workHalfDays, long amountCents, String currency,
                        Instant validatedAt) {}

    /** Vérification publique (API-SEC-06) : limite par IP, format validé avant toute requête en base. */
    @GetMapping("/api/verify/{code}")
    VerifyResult verify(@PathVariable String code, HttpServletRequest request) {
        limits.check(Limit.VERIFY, ClientIp.of(request));
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        if (!SealedTimesheets.isCodeFormat(normalized)) throw new ApiException.NotFound();
        SealedTimesheets.Verification v = sealed.verify(normalized).orElseThrow(ApiException.NotFound::new);
        SealedDocument d = v.document();
        return new VerifyResult(v.kind(), v.intact(), normalized, d.status(), d.freelancerName(), d.missionName(), d.poNumber(),
                d.year(), d.month1(), d.totals().workHalfDays(), d.totals().amountCents(), d.currency(), d.validatedAt());
    }
}
