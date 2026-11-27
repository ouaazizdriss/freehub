package com.freelancehub.notification.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Envoi des e-mails ({@code freelancehub.mail}), mêmes variables que Next.js.
 * <ul>
 *   <li>{@code smtp-url} ({@code SMTP_URL}) : {@code smtp://} (STARTTLS exigé) ou {@code smtps://} ; vide : e-mails
 *       seulement journalisés, sauf en production (échec explicite, refusé au démarrage par {@code ProductionChecks}) ;</li>
 *   <li>{@code from} ({@code MAIL_FROM}) : expéditeur ;</li>
 *   <li>{@code enabled} : {@code false} force le journal seul même si {@code SMTP_URL} est défini (e2e) ;
 *       interdit en production ;</li>
 *   <li>{@code max-concurrent} : connexions SMTP simultanées (les relais limitent les connexions par compte).</li>
 * </ul>
 */
@ConfigurationProperties("freelancehub.mail")
record MailProperties(@DefaultValue("true") boolean enabled, String smtpUrl,
                      @DefaultValue(MailProperties.DEFAULT_FROM) String from, @DefaultValue("2") int maxConcurrent) {

    static final String DEFAULT_FROM = "Freelance Hub <no-reply@freelancehub.local>";

    boolean smtpConfigured() {
        return smtpUrl != null && !smtpUrl.isBlank();
    }

    /** Jamais l'URL SMTP (elle contient le mot de passe). */
    @Override
    public String toString() {
        return "MailProperties[enabled=" + enabled + ", smtp=" + smtpConfigured() + ", maxConcurrent=" + maxConcurrent + "]";
    }
}
