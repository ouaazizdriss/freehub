package com.freelancehub.notification.internal;

import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.referential.Referential;
import com.freelancehub.referential.Referential.ExpectedTimesheet;
import com.freelancehub.shared.Ids;
import com.freelancehub.timesheet.Timesheets;
import com.freelancehub.timesheet.Timesheets.Lodged;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Relances (portage de {@code POST /api/cron/reminders}) : J-3 avant l'échéance de la période de clôture, rappel aux
 * freelances dont un CRA attendu n'est ni soumis ni validé ; lendemain de l'échéance, avis de retard. Une relance par
 * (freelance, mois, type), réservée dans {@code ReminderLog} (contrainte d'unicité) AVANT l'envoi : deux exécutions
 * qui se chevauchent (verrou expiré, rattrapage par {@link #run(LocalDate)}) n'envoient jamais deux fois. Échec
 * d'envoi : la réservation est retirée pour qu'une nouvelle exécution réessaie.
 * <p>
 * Pas de transaction englobante : chaque réservation est validée seule, avant l'envoi. {@link #run(LocalDate)} rejoue
 * une journée (tests, rattrapage) ; la tâche planifiée est {@link ReminderSchedule}.
 */
@Service
class Reminders {

    private static final Logger log = LoggerFactory.getLogger(Reminders.class);

    /** {@code kind} : « J-3 », « LATE », ou {@code null} les jours sans relance. */
    record Result(LocalDate today, YearMonth period, String kind, int sent) {}

    private final Referential referential;
    private final Timesheets timesheets;
    private final Mailer mailer;
    private final MailTemplates templates;
    private final JdbcClient jdbc;

    Reminders(Referential referential, Timesheets timesheets, Mailer mailer, MailTemplates templates, JdbcClient jdbc) {
        this.referential = referential;
        this.timesheets = timesheets;
        this.mailer = mailer;
        this.templates = templates;
        this.jdbc = jdbc;
    }

    /** Relance du jour pour une échéance ({@code reminderFor} de {@code alerts.ts}). */
    static String kindFor(LocalDate today, LocalDate deadline) {
        long left = BusinessCalendar.daysBetween(today, deadline);
        if (left == 3) return "J-3";
        if (left == -1) return "LATE";
        return null;
    }

    Result run(LocalDate today) {
        // Période dont l'échéance tombe dans 3 jours (période en cours), ou a expiré hier (période précédente).
        YearMonth period = null;
        String kind = null;
        for (YearMonth candidate : List.of(BusinessCalendar.closingPeriod(today),
                BusinessCalendar.closingPeriod(today.withDayOfMonth(1)))) {
            kind = kindFor(today, BusinessCalendar.closingDeadline(candidate));
            if (kind != null) {
                period = candidate;
                break;
            }
        }
        if (kind == null) {
            log.info("[relances] {} : pas de relance ce jour", today);
            return new Result(today, null, null, 0);
        }

        Set<Lodged> lodged = timesheets.lodged(period);
        Map<String, ExpectedTimesheet> byFreelancer = new LinkedHashMap<>();
        for (ExpectedTimesheet e : referential.expectedTimesheets(period))
            if (!lodged.contains(new Lodged(e.freelancerId(), e.purchaseOrderId()))) byFreelancer.put(e.freelancerId(), e);
        String label = Fr.month(period);
        String deadline = Fr.longDate(BusinessCalendar.closingDeadline(period));

        int sent = 0;
        for (ExpectedTimesheet m : byFreelancer.values()) {
            if (!reserve(m.freelancerId(), period, kind)) continue; // déjà relancé
            if (mailer.send(templates.reminder(m.email(), m.freelancerName(), label, deadline, kind)).delivered()) sent++;
            else release(m.freelancerId(), period, kind);
        }
        log.info("[relances] {} : {} pour {}, {} envoyée(s)", today, kind, period, sent);
        return new Result(today, period, kind, sent);
    }

    /** Réservation atomique : faux si la relance existe déjà (index unique freelance, mois, type). */
    private boolean reserve(String freelancerId, YearMonth period, String kind) {
        return jdbc.sql("""
                INSERT INTO "ReminderLog" (id, "freelancerId", month, kind) VALUES (:id, :f, :month, :kind)
                ON CONFLICT ("freelancerId", month, kind) DO NOTHING
                """).param("id", Ids.newId()).param("f", freelancerId).param("month", period.atDay(1)).param("kind", kind)
                .update() == 1;
    }

    private void release(String freelancerId, YearMonth period, String kind) {
        jdbc.sql("DELETE FROM \"ReminderLog\" WHERE \"freelancerId\" = :f AND month = :month AND kind = :kind")
                .param("f", freelancerId).param("month", period.atDay(1)).param("kind", kind).update();
    }
}
