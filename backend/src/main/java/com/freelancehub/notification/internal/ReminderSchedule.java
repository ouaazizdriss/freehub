package com.freelancehub.notification.internal;

import com.freelancehub.calendar.BusinessCalendar;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Relances quotidiennes, planifiées par Spring seul (la route cron de Next.js n'existe plus depuis E8b). Actives par
 * défaut ; {@code freelancehub.notification.enabled=false} ou {@code freelancehub.notification.reminders.enabled=false}
 * les retire : aucune relance ne part alors (refusé en production). ShedLock : une instance à la fois ; une exécution
 * qui en chevauche une autre ne renvoie rien ({@code ReminderLog}). Heure du fuseau métier ; une exécution
 * supplémentaire le même jour ne renvoie rien et réessaie les échecs.
 */
@Component
@ConditionalOnProperty(prefix = "freelancehub.notification", name = {"enabled", "reminders.enabled"}, havingValue = "true",
        matchIfMissing = true)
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
