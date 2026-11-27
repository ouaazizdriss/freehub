package com.freelancehub.absence.internal;

import com.freelancehub.shared.ApiException;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/absences")
class AbsenceController {

    private final AbsenceService service;

    AbsenceController(AbsenceService service) {
        this.service = service;
    }

    @GetMapping
    List<AbsenceService.AbsenceRow> mine() {
        return service.mine();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    AbsenceService.Outcome declare(@RequestBody AbsenceService.DeclareInput in) {
        return service.declare(in);
    }

    @DeleteMapping("/{id}")
    AbsenceService.Outcome cancel(@PathVariable String id) {
        return service.cancel(id);
    }

    @GetMapping("/board")
    AbsenceService.Board board(@RequestParam String month) {
        try {
            return service.board(YearMonth.parse(month));
        } catch (DateTimeParseException e) {
            throw new ApiException.Validation("Mois invalide (AAAA-MM).");
        }
    }
}
