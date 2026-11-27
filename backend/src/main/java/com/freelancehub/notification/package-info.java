/**
 * E-mails et relances (E6). Écouteurs {@code @ApplicationModuleListener} après commit, par le registre de publications
 * (ADR-0013, ADR-0014) : une action annulée n'envoie rien, une panne SMTP laisse la publication en échec, reprise plus
 * tard. Relances J-3 et retard planifiées (ShedLock), réservées dans {@code ReminderLog} avant l'envoi. Actif seulement
 * quand le module est basculé ({@code freelancehub.notification.enabled}, avec {@code BACKEND_NOTIFICATION=spring}
 * côté Next.js) : un seul des deux backends envoie.
 */
@ApplicationModule(displayName = "Notification",
        allowedDependencies = { "shared", "platform", "identity", "calendar", "referential", "timesheet", "absence" })
package com.freelancehub.notification;

import org.springframework.modulith.ApplicationModule;
