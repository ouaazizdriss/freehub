/**
 * Export RGPD (droit d'accès, {@code GET /api/gdpr/export}) et rétention (contrat {@code Purgeable} de shared, E7).
 * <p>
 * L'export compose les API des modules qui détiennent les données de la personne (dont absence, compliance et
 * notification, ajoutés au blueprint : absences, pièces, signature et relances font partie de l'export). La purge
 * n'appelle aucun module par son nom : elle exécute les {@code Purgeable} de chacun, sur sa propre connexion
 * ({@code fh_retention}), et ne lit ni n'écrit aucune table.
 */
@ApplicationModule(displayName = "GDPR",
        allowedDependencies = { "shared", "platform", "identity", "referential", "timesheet", "audit", "absence",
                "compliance", "notification" })
package com.freelancehub.gdpr;

import org.springframework.modulith.ApplicationModule;
