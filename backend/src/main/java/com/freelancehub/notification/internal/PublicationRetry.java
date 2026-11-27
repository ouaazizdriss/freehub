package com.freelancehub.notification.internal;

import java.time.Duration;
import java.time.Instant;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Reprise des publications en échec (ADR-0014, G-03 ; ENF-DISPO-04) : un e-mail refusé par un SMTP en panne laisse sa
 * publication en échec ; elle est resoumise toutes les {@code retry.interval} dès qu'elle a plus de {@code retry.min-age}
 * (5 minutes) depuis sa dernière tentative, jusqu'au retour du service. Les publications laissées en cours par un arrêt
 * brutal sont republiées au redémarrage ({@code republish-outstanding-events-on-restart}). Au plus 20 en vol à la fois.
 * Active avec les écouteurs ({@code freelancehub.notification.enabled}, vrai par défaut).
 */
@Component
@ConditionalOnBooleanProperty(name = "freelancehub.notification.enabled", matchIfMissing = true)
class PublicationRetry {

    private final IncompleteEventPublications publications;
    private final Duration minAge;

    PublicationRetry(IncompleteEventPublications publications,
                     @Value("${freelancehub.notification.retry.min-age:PT5M}") Duration minAge) {
        this.publications = publications;
        this.minAge = minAge;
    }

    @Scheduled(fixedDelayString = "${freelancehub.notification.retry.interval:PT1M}",
            initialDelayString = "${freelancehub.notification.retry.interval:PT1M}")
    @SchedulerLock(name = "notification-retry", lockAtMostFor = "PT5M")
    public void resubmitFailed() {
        Instant before = Instant.now().minus(minAge);
        publications.resubmitIncompletePublications(ResubmissionOptions.defaults()
                .withMinAge(minAge)
                .withBatchSize(50)
                .withMaxInFlight(20)
                .withFilter(p -> !p.getLastPublicationDate().isAfter(before)));
    }
}
