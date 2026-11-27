package com.freelancehub.notification;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** API du module notification pour l'export RGPD (gdpr, E7) : relances envoyées à un freelance. */
public interface ReminderHistory {

    /**
     * Relances du freelance (ordre de la table, comme Prisma), pour lui-même ou l'Admin
     * ({@code CurrentUser.requirePersonalDataOf}).
     */
    List<Reminder> personalData(String freelancerId);

    /** {@code kind} : « J-3 » ou « LATE ». */
    record Reminder(LocalDate month, String kind, Instant sentAt) {}
}
