package com.freelancehub.notification.internal;

import com.freelancehub.notification.ReminderHistory;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Purgeable;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Journal des relances ({@code ReminderLog}) : export RGPD et rétention d'un an (portage de {@code scripts/retention.ts},
 * même durée que les traces de téléchargement).
 */
@Component
class ReminderLogs implements ReminderHistory, Purgeable {

    static final int REMINDER_LOG_MONTHS = 12;

    private final JdbcClient jdbc;

    ReminderLogs(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Reminder> personalData(String freelancerId) {
        CurrentUser.get().requirePersonalDataOf(freelancerId, null);
        return jdbc.sql("SELECT month, kind, \"sentAt\" FROM \"ReminderLog\" WHERE \"freelancerId\" = :id")
                .param("id", freelancerId)
                .query((rs, i) -> new Reminder(rs.getObject("month", LocalDate.class), rs.getString("kind"),
                        rs.getTimestamp("sentAt").toInstant())).list();
    }

    @Override
    public String name() {
        return "notification";
    }

    @Override
    public List<Line> count(Run run) {
        int n = run.jdbc().sql("SELECT count(*) FROM \"ReminderLog\" WHERE \"sentAt\" < :cutoff")
                .param("cutoff", cutoff(run)).query(Integer.class).single();
        return List.of(new Line(5, "Relances de plus d'un an", n));
    }

    @Override
    public void purge(Run run) {
        run.jdbc().sql("DELETE FROM \"ReminderLog\" WHERE \"sentAt\" < :cutoff").param("cutoff", cutoff(run)).update();
    }

    private static LocalDateTime cutoff(Run run) {
        return run.ago(0, REMINDER_LOG_MONTHS);
    }
}
