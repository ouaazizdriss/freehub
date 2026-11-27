package com.freelancehub.notification.internal;

import com.freelancehub.calendar.BusinessCalendar;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Relances quotidiennes (remplace l'appel de {@code POST /api/cron/reminders} par un planificateur externe). Actives
 * seulement si le module est basculé ET {@code freelancehub.notification.reminders.enabled=true} (faux par défaut) :
 * jamais deux planificateurs à la fois, sauf erreur de configuration, auquel cas {@code ReminderLog} empêche tout
 * doublon. Heure du fuseau métier ; une exécution supplémentaire le même jour ne renvoie rien et réessaie les échecs.
 */
@Component
@ConditionalOnProperty(prefix = "freelancehub.notification", name = {"enabled", "reminders.enabled"}, havingValue = "true")
class ReminderSchedule {

    private final Reminders reminders;

    ReminderSchedule(Reminders reminders) {
        this.reminders = reminders;
    }

    @Scheduled(cron = "${freelancehub.notification.reminders.cron:0 0 8 * * *}", zone = "Africa/Casablanca")
    @SchedulerLock(name = "notification-reminders", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void daily() {
        reminders.run(BusinessCalendar.today());
    }
}
