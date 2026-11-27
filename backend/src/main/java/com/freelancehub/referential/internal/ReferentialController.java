package com.freelancehub.referential.internal;

import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Role;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Référentiel (contrat 2.4 § 3.2) : lecture Manager (périmètre), Admin et Finance ; écriture Admin. */
@RestController
@RequestMapping("/api/referential")
class ReferentialController {

    private final ReferentialQueries queries;
    private final ReferentialService service;

    ReferentialController(ReferentialQueries queries, ReferentialService service) {
        this.queries = queries;
        this.service = service;
    }

    /** Lecture : Manager (son périmètre), Admin et Finance (tout), comme missionScope / freelancerScope. */
    private static CurrentUser viewer() {
        return CurrentUser.get().require(Role.MANAGER, Role.ADMIN, Role.FINANCE);
    }

    record Created(String id) {}

    record Active(Boolean active) {}

    @GetMapping("/freelancers")
    List<ReferentialQueries.FreelancerRow> freelancers() {
        return queries.listFreelancers(viewer(), BusinessCalendar.today());
    }

    @GetMapping("/freelancers/{id}")
    ReferentialQueries.FreelancerDetail freelancer(@PathVariable String id) {
        return queries.getFreelancer(viewer(), id).orElseThrow(ApiException.NotFound::new);
    }

    @PostMapping("/freelancers")
    @ResponseStatus(HttpStatus.CREATED)
    Created createFreelancer(@RequestBody ReferentialService.FreelancerInput in) {
        return new Created(service.createFreelancer(in));
    }

    @PutMapping("/freelancers/{id}")
    Map<String, Boolean> updateFreelancer(@PathVariable String id, @RequestBody ReferentialService.FreelancerInput in) {
        service.updateFreelancer(id, in);
        return Map.of("ok", true);
    }

    @PatchMapping("/freelancers/{id}/active")
    Map<String, Boolean> setActive(@PathVariable String id, @RequestBody Active in) {
        if (in.active() == null) throw new ApiException.Validation("Requête invalide.");
        service.setActive(id, in.active());
        return Map.of("active", in.active());
    }

    @GetMapping("/missions")
    List<ReferentialQueries.MissionView> missions() {
        return queries.listMissions(viewer());
    }

    @GetMapping("/mission-options")
    List<ReferentialQueries.MissionOption> missionOptions() {
        CurrentUser.get().require(Role.ADMIN);
        return queries.listMissionOptions();
    }

    @GetMapping("/managers")
    List<ReferentialQueries.Named> managers() {
        CurrentUser.get().require(Role.ADMIN);
        return queries.listManagers();
    }

    @PostMapping("/missions")
    @ResponseStatus(HttpStatus.CREATED)
    Created createMission(@RequestBody ReferentialService.MissionInput in) {
        return new Created(service.createMission(in));
    }

    @PostMapping("/purchase-orders")
    @ResponseStatus(HttpStatus.CREATED)
    Created createPurchaseOrder(@RequestBody ReferentialService.PurchaseOrderInput in) {
        return new Created(service.createPurchaseOrder(in));
    }

    @PostMapping("/contracts")
    @ResponseStatus(HttpStatus.CREATED)
    Created createContract(@RequestBody ReferentialService.ContractInput in) {
        return new Created(service.createContract(in));
    }

    @PatchMapping("/contracts/{id}")
    Map<String, Boolean> updateContract(@PathVariable String id, @RequestBody ReferentialService.ContractUpdate in) {
        service.updateContract(id, in);
        return Map.of("ok", true);
    }

    /** « Mes missions » : contrats du freelance connecté, avec la consommation de chaque BC. */
    @GetMapping("/me/contracts")
    List<ReferentialQueries.MyContract> myContracts() {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE);
        if (user.freelancerId() == null) throw new ApiException.NotFound();
        return queries.myContracts(user.freelancerId());
    }
}
