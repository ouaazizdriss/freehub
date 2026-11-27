/**
 * E-mails et relances (E6). Écouteurs {@code @ApplicationModuleListener} après commit, par le registre de publications
 * (ADR-0013, ADR-0014) : une action annulée n'envoie rien, une panne SMTP laisse la publication en échec, reprise plus
 * tard. Relances J-3 et retard planifiées (ShedLock), réservées dans {@code ReminderLog} avant l'envoi. Seul expéditeur
 * depuis E8b, actif par défaut : {@code freelancehub.notification.enabled} et {@code .reminders.enabled} ne sont mis à
 * {@code false} que pour les tests et les tâches ponctuelles (profils migrate et retention) ; refusé en production.
 */
@ApplicationModule(displayName = "Notification",
        allowedDependencies = { "shared", "platform", "identity", "calendar", "referential", "timesheet", "absence" })
package com.freelancehub.notification;

import org.springframework.modulith.ApplicationModule;
