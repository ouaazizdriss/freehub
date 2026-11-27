/**
 * Pilotage en lecture seule (E7, ADR-0018) : tableau de bord et alertes ({@code /api/reporting}), lus dans des vues SQL
 * possédées par le module ({@code reporting_*}, V13 et V15), sans écriture ni entité. Réutilise les règles pures du
 * référentiel ({@code referential.Health} : niveau des BC, état des pièces) et le calendrier de clôture
 * ({@code calendar.BusinessCalendar}) plutôt que de les dupliquer.
 */
@ApplicationModule(displayName = "Reporting", allowedDependencies = { "shared", "platform", "calendar", "referential" })
package com.freelancehub.reporting;

import org.springframework.modulith.ApplicationModule;
