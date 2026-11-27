package com.freelancehub.notification.internal;

import javax.sql.DataSource;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Tâches planifiées du module, actives seulement quand il est basculé ({@code freelancehub.notification.enabled},
 * en même temps que {@code BACKEND_NOTIFICATION=spring} côté Next.js) : reprise des publications en échec et relances.
 * ShedLock (table {@code shedlock}, V14, heure de la base) : une seule instance exécute chaque tâche à la fois.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("freelancehub.notification.enabled")
@EnableScheduling
@EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
class NotificationScheduling {

    private static final Logger log = LoggerFactory.getLogger(NotificationScheduling.class);

    @Bean
    LockProvider lockProvider(DataSource dataSource) {
        return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
                .withJdbcTemplate(new JdbcTemplate(dataSource))
                .usingDbTime()
                .build());
    }

    /** État au démarrage, sans aucune valeur de configuration (invariant 10). */
    @Bean
    ApplicationRunner notificationStatus(Mailer mailer,
                                         @Value("${freelancehub.notification.reminders.enabled:false}") boolean reminders,
                                         @Value("${freelancehub.notification.reminders.cron:0 0 8 * * *}") String cron) {
        return (ApplicationArguments args) -> {
            log.info("[notification] E-mails envoyés par Spring après commit (envoi : {}) ; relances {}", mailer.mode(),
                    !reminders ? "désactivées" : "-".equals(cron.trim()) ? "sans planification (cron « - »)"
                            : "planifiées (" + cron + ", Africa/Casablanca)");
            if (!reminders)
                log.warn("[notification] Relances désactivées : avec BACKEND_NOTIFICATION=spring, la route Next.js "
                        + "/api/cron/reminders ne les envoie plus. Activer freelancehub.notification.reminders.enabled.");
        };
    }
}
