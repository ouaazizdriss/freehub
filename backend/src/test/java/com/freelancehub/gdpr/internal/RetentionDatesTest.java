package com.freelancehub.gdpr.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** Seuils de la purge : mêmes calculs que {@code ago()} et {@code fiscalCutoff()} de scripts/retention.ts (Date UTC). */
class RetentionDatesTest {

    @Test
    void ago_keeps_the_time_and_overflows_the_day_like_javascript_dates() {
        Instant now = Instant.parse("2026-11-24T10:22:33.123Z");
        assertThat(RetentionPurge.ago(now, 3, 0)).isEqualTo(LocalDateTime.parse("2023-11-24T10:22:33.123"));
        assertThat(RetentionPurge.ago(now, 0, 12)).isEqualTo(LocalDateTime.parse("2025-11-24T10:22:33.123"));
        assertThat(RetentionPurge.ago(now, 0, 13)).isEqualTo(LocalDateTime.parse("2025-10-24T10:22:33.123"));
        // new Date("2026-03-31") puis setUTCFullYear(2026, 1) : 31 février → 3 mars.
        assertThat(RetentionPurge.ago(Instant.parse("2026-03-31T08:00:00Z"), 0, 1)).isEqualTo(LocalDateTime.parse("2026-03-03T08:00"));
        // 29 février 2028 - 1 an : 29 février 2027 → 1er mars 2027.
        assertThat(RetentionPurge.ago(Instant.parse("2028-02-29T00:00:00Z"), 1, 0)).isEqualTo(LocalDateTime.parse("2027-03-01T00:00"));
        // Mois négatif : année précédente.
        assertThat(RetentionPurge.ago(Instant.parse("2026-01-15T00:00:00Z"), 0, 12)).isEqualTo(LocalDateTime.parse("2025-01-15T00:00"));
    }

    @Test
    void fiscal_cutoff_is_the_day_after_the_last_closed_fiscal_year() {
        Instant now = Instant.parse("2026-11-24T10:00:00Z");
        // Exercice calendaire : le 24/11/2026, l'exercice 2015 est le dernier clos depuis 10 ans.
        assertThat(RetentionPurge.fiscalCutoff(now, 12, 10)).isEqualTo(LocalDateTime.parse("2016-01-01T00:00"));
        assertThat(RetentionPurge.fiscalCutoff(Instant.parse("2036-11-05T00:00:00Z"), 12, 10))
                .isEqualTo(LocalDateTime.parse("2026-01-01T00:00"));
        // Clôture fin juin : Date.UTC(année, 6, 1) = 1er juillet.
        assertThat(RetentionPurge.fiscalCutoff(now, 6, 10)).isEqualTo(LocalDateTime.parse("2016-07-01T00:00"));
        assertThat(RetentionPurge.fiscalCutoff(Instant.parse("2026-03-01T00:00:00Z"), 6, 10))
                .isEqualTo(LocalDateTime.parse("2015-07-01T00:00"));
    }
}
