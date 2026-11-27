package com.freelancehub.reporting.internal;

import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Role;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Pilotage (contrat 2.4 § 3.2) : Manager (ses missions), Admin et Finance (tout), comme {@code PILOTAGE_VIEWERS}.
 * {@code /dashboard} renvoie l'objet de {@code dashboard()} (alertes comprises) ; {@code /alerts}, les alertes seules.
 */
@RestController
@RequestMapping("/api/reporting")
class ReportingController {

    private final Dashboards dashboards;

    ReportingController(Dashboards dashboards) {
        this.dashboards = dashboards;
    }

    private static CurrentUser viewer() {
        return CurrentUser.get().require(Role.MANAGER, Role.ADMIN, Role.FINANCE);
    }

    @GetMapping("/dashboard")
    Dashboards.Dashboard dashboard() {
        return dashboards.dashboard(viewer(), BusinessCalendar.today());
    }

    @GetMapping("/alerts")
    List<Alerts.Alert> alerts() {
        return dashboards.dashboard(viewer(), BusinessCalendar.today()).alerts();
    }
}
