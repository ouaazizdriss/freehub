package com.freelancehub.timesheet.internal;

import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.Checks;
import com.freelancehub.timesheet.internal.Rules.Day;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API du CRA (contrat 2.4 § 3.2). Version du CRA = ETag ; les écritures par identifiant exigent If-Match (428 sans,
 * 412 si périmée). Les variantes par clé naturelle ({@code /draft}, {@code /submit}) reprennent exactement les
 * Server Actions {@code saveDraft} et {@code submitTimesheet} (le brouillon n'existe qu'à la première saisie).
 */
@RestController
@RequestMapping("/api/timesheets")
class TimesheetController {

    private final TimesheetService service;
    private final TimesheetQueries queries;

    TimesheetController(TimesheetService service, TimesheetQueries queries) {
        this.service = service;
        this.queries = queries;
    }

    // ---------- Entrées (équivalent des schémas Zod : toute entrée invalide → INVALID sans détail) ----------

    record DayInput(String date, Integer workHalfDays, Integer absenceHalfDays, String half, Integer overtimeHours,
                    Boolean onCall, String comment, String exceptionReason) {}

    record DraftInput(String poId, String month, Integer version, List<DayInput> days) {}

    record KeyInput(String poId, String month, Integer version) {}

    record DaysInput(List<DayInput> days) {}

    record DecisionInput(String kind, String reason) {}

    private static ApiException invalid() {
        return TimesheetService.invalid(List.of());
    }

    static YearMonth month(String value) {
        if (value == null || !value.matches("^\\d{4}-(0[1-9]|1[0-2])$")) throw invalid();
        return YearMonth.parse(value);
    }

    private static String id(String value) {
        if (value == null || value.isEmpty() || value.length() > 64) throw invalid();
        return value;
    }

    private static int range(Integer v, int min, int max) {
        if (v == null || v < min || v > max) throw invalid();
        return v;
    }

    private static String text(String v) {
        if (v != null && v.length() > Rules.MAX_COMMENT_LENGTH) throw invalid();
        return v;
    }

    static List<Day> days(List<DayInput> input) {
        if (input == null || input.size() > 31) throw invalid();
        List<Day> out = new ArrayList<>();
        for (DayInput d : input) {
            if (d == null || d.onCall() == null) throw invalid();
            LocalDate date = d.date() == null ? null : Checks.parseDate(d.date());
            if (date == null && (d.date() == null || !d.date().matches("^\\d{4}-\\d{2}-\\d{2}$"))) throw invalid();
            if (date == null) throw invalid();
            if (d.half() != null && !Set.of("AM", "PM").contains(d.half())) throw invalid();
            out.add(new Day(date, range(d.workHalfDays(), 0, 2), range(d.absenceHalfDays(), 0, 2), d.half(),
                    range(d.overtimeHours(), 0, 24), d.onCall(), text(d.comment()), text(d.exceptionReason())));
        }
        return out;
    }

    static int ifMatch(String header) {
        if (header == null || header.isBlank()) throw new ApiException.PreconditionRequired();
        String v = header.trim().replaceFirst("^W/", "").replace("\"", "");
        try {
            int n = Integer.parseInt(v);
            if (n < 0) throw new ApiException.VersionMismatch();
            return n;
        } catch (NumberFormatException e) {
            throw new ApiException.VersionMismatch();
        }
    }

    private static <T> ResponseEntity<T> withEtag(HttpStatus status, Object version, T body) {
        ResponseEntity.BodyBuilder b = ResponseEntity.status(status);
        if (version != null) b.header(HttpHeaders.ETAG, "\"" + version + "\"");
        return b.body(body);
    }

    // ---------- Saisie ----------

    @GetMapping("/editor")
    TimesheetQueries.Editor editor(@RequestParam String month, @RequestParam(required = false) String poId) {
        return queries.editor(month(month), poId).orElseThrow(ApiException.NotFound::new);
    }

    @PostMapping
    ResponseEntity<TimesheetService.Created> create(@RequestBody KeyInput in) {
        TimesheetService.Created c = service.create(id(in.poId()), month(in.month()));
        return withEtag(c.created() ? HttpStatus.CREATED : HttpStatus.OK, c.version(), c);
    }

    @PutMapping("/draft")
    ResponseEntity<TimesheetService.Saved> draft(@RequestBody DraftInput in) {
        if (in.version() != null && in.version() < 0) throw invalid();
        TimesheetService.Saved s = service.saveDraft(id(in.poId()), month(in.month()), in.version(), days(in.days()));
        return withEtag(HttpStatus.OK, s.version(), s);
    }

    @PutMapping("/{id}/days")
    ResponseEntity<TimesheetService.Saved> days(@PathVariable String id, @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                                @RequestBody DaysInput in) {
        int version = ifMatch(ifMatch);
        TimesheetService.Key key = service.keyOf(id);
        TimesheetService.Saved s = service.saveDraft(key.poId(), key.month(), version, days(in.days()));
        return withEtag(HttpStatus.OK, s.version(), s);
    }

    @PostMapping("/submit")
    ResponseEntity<TimesheetService.Submitted> submit(@RequestBody KeyInput in) {
        if (in.version() == null || in.version() < 0) throw invalid();
        TimesheetService.Submitted s = service.submit(id(in.poId()), month(in.month()), in.version());
        return withEtag(HttpStatus.OK, s.version(), s);
    }

    @PostMapping("/{id}/submit")
    ResponseEntity<TimesheetService.Submitted> submitById(@PathVariable String id,
                                                          @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        int version = ifMatch(ifMatch);
        TimesheetService.Key key = service.keyOf(id);
        TimesheetService.Submitted s = service.submit(key.poId(), key.month(), version);
        return withEtag(HttpStatus.OK, s.version(), s);
    }

    // ---------- Validation ----------

    @PostMapping("/{id}/decision")
    ResponseEntity<TimesheetService.Decided> decision(@PathVariable String id,
                                                      @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                                      @RequestBody DecisionInput in) {
        int version = ifMatch(ifMatch);
        TimesheetService.Decided d = switch (in.kind() == null ? "" : in.kind()) {
            case "VALIDATE" -> service.decide(id(id), version, true, null);
            case "REJECT" -> service.decide(id(id), version, false, TimesheetService.checkReason(in.reason()));
            default -> throw invalid();
        };
        return withEtag(HttpStatus.OK, d.version(), d);
    }

    @PostMapping("/validate-clean")
    TimesheetService.Bulk validateClean() {
        return service.validateAllClean();
    }

    @GetMapping("/queue")
    List<TimesheetQueries.Row> queue(@RequestParam(defaultValue = "SUBMITTED") String filter) {
        return queries.queue(filter);
    }

    @GetMapping("/queue/counts")
    Map<String, Integer> counts() {
        return queries.counts();
    }

    @GetMapping("/pending-count")
    Map<String, Integer> pending() {
        return Map.of("count", queries.pendingCount());
    }

    @GetMapping("/{id}/review")
    ResponseEntity<TimesheetQueries.Review> review(@PathVariable String id) {
        TimesheetQueries.Review r = queries.review(id(id)).orElseThrow(ApiException.NotFound::new);
        return withEtag(HttpStatus.OK, r.version(), r);
    }

    @GetMapping
    List<TimesheetQueries.Row> list() {
        return queries.list();
    }
}
