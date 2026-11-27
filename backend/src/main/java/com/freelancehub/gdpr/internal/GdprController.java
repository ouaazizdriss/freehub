package com.freelancehub.gdpr.internal;

import com.freelancehub.platform.FileResponses;
import com.freelancehub.platform.RateLimits;
import com.freelancehub.platform.RateLimits.Limit;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Role;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Export RGPD (contrat 2.4 § 3.2, remplace R-06) : le freelance exporte ses propres données ({@code freelancerId}
 * ignoré), l'Admin celles de n'importe quel freelance ; autres rôles 403, fiche inconnue 404. Limite « rgpdExport »
 * (5 par heure et par utilisateur, compteurs partagés avec Next.js). JSON en pièce jointe, journalisé RGPD_EXPORT.
 */
@RestController
@RequestMapping("/api/gdpr")
class GdprController {

    private final PersonalDataExport exports;
    private final RateLimits limits;

    GdprController(PersonalDataExport exports, RateLimits limits) {
        this.exports = exports;
        this.limits = limits;
    }

    @GetMapping("/export")
    ResponseEntity<byte[]> export(@RequestParam(required = false) String freelancerId) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE, Role.ADMIN);
        limits.check(Limit.RGPD_EXPORT, user.id());
        String subject = user.role() == Role.FREELANCE ? user.freelancerId() : freelancerId;
        PersonalDataExport.Export export = exports.export(subject).orElseThrow(ApiException.NotFound::new);
        return FileResponses.of(export.json().getBytes(StandardCharsets.UTF_8), "application/json; charset=utf-8",
                FileResponses.fileName("donnees", export.freelancerName()) + ".json", "attachment");
    }
}
