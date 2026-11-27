package com.freelancehub.notification.internal;

import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Envoi d'un e-mail (portage de {@code sendMail()} de {@code src/lib/notify.ts}).
 * <ul>
 *   <li>Transport : {@code SMTP_URL} ; à défaut un {@link JavaMailSender} configuré ({@code spring.mail.*}, tests) ;
 *       à défaut journal seulement (développement, e2e) ;</li>
 *   <li>production sans SMTP : échec explicite, jamais de faux succès (la publication reste à reprendre) ;</li>
 *   <li>en-têtes sans retour à la ligne (anti-injection) ; adresses masquées dans les journaux ; jamais l'URL SMTP ;</li>
 *   <li>au plus {@code max-concurrent} connexions SMTP simultanées (« Tout valider » envoie jusqu'à 300 e-mails).</li>
 * </ul>
 * Un échec ne fait jamais échouer l'action métier : l'appelant (écouteur après commit, relance) décide de la reprise.
 */
@Component
class Mailer {

    private static final Logger log = LoggerFactory.getLogger(Mailer.class);

    /** {@code FAILED} : à réessayer (SMTP injoignable, refus temporaire) ; {@code REJECTED} : définitif (adresse refusée). */
    enum Outcome {
        SENT, LOGGED, FAILED, REJECTED;

        boolean delivered() {
            return this == SENT || this == LOGGED;
        }
    }

    private final JavaMailSender sender;
    private final String from;
    private final boolean production;
    private final Semaphore slots;

    Mailer(MailProperties props, ObjectProvider<JavaMailSender> configured, Environment env) {
        this.production = env.acceptsProfiles(Profiles.of("prod"));
        this.from = props.from();
        this.slots = new Semaphore(Math.max(1, props.maxConcurrent()));
        if (!props.enabled()) this.sender = null;
        else if (props.smtpConfigured()) this.sender = SmtpSettings.parse(props.smtpUrl()).sender();
        else this.sender = configured.getIfUnique();
        if (sender != null) fromAddress(); // expéditeur vérifié au démarrage plutôt qu'au premier envoi
    }

    /** Mode d'envoi pour le journal de démarrage (jamais de valeur de configuration). */
    String mode() {
        if (sender != null) return "SMTP";
        return production ? "aucun : production sans SMTP, envois en échec" : "journal seulement (pas de SMTP)";
    }

    Outcome send(Mail mail) {
        String subject = header(mail.subject());
        String to = header(mail.to());
        if (sender == null) {
            if (production) {
                log.error("[mail] SMTP_URL non configuré : message non envoyé {}", Masking.emailsIn(subject));
                return Outcome.FAILED;
            }
            log.info("[mail] {} → {}", Masking.emailsIn(subject), Masking.email(to));
            return Outcome.LOGGED;
        }
        InternetAddress recipient;
        try {
            recipient = new InternetAddress(to, true);
        } catch (AddressException e) {
            log.error("[mail] adresse invalide, message abandonné {} → {}", Masking.emailsIn(subject), Masking.email(to));
            return Outcome.REJECTED;
        }
        try {
            slots.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("[mail] envoi interrompu {}", Masking.emailsIn(subject));
            return Outcome.FAILED;
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            message.setFrom(fromAddress());
            message.setRecipient(Message.RecipientType.TO, recipient);
            message.setSubject(subject, "UTF-8");
            message.setText(mail.text(), "UTF-8");
            message.setSentDate(new Date());
            sender.send(message);
            return Outcome.SENT;
        } catch (RuntimeException | MessagingException e) {
            // MailException et toute erreur imprévue du transport : jamais propagée (une relance réservée serait perdue).
            boolean permanent = permanent(e);
            log.error("[mail] échec d'envoi {} {}{}", Masking.emailsIn(subject), describe(e),
                    permanent ? " (définitif, message abandonné)" : "");
            return permanent ? Outcome.REJECTED : Outcome.FAILED;
        } finally {
            slots.release();
        }
    }

    /** MAIL_FROM (« Nom <adresse> »), nom encodé en UTF-8 si besoin. */
    private InternetAddress fromAddress() {
        try {
            InternetAddress parsed = new InternetAddress(from, true);
            return new InternetAddress(parsed.getAddress(), parsed.getPersonal(), "UTF-8");
        } catch (AddressException | UnsupportedEncodingException e) {
            throw new IllegalStateException("MAIL_FROM illisible : adresse d'expéditeur invalide");
        }
    }

    /** Retire les retours à la ligne d'un en-tête puis rogne comme {@code String.prototype.trim()} (anti-injection). */
    static String header(String s) {
        if (s == null) return "";
        String flat = s.replaceAll("[\\r\\n]+", " ");
        int start = 0, end = flat.length();
        while (start < end && jsWhitespace(flat.charAt(start))) start++;
        while (end > start && jsWhitespace(flat.charAt(end - 1))) end--;
        return flat.substring(start, end);
    }

    private static boolean jsWhitespace(char c) {
        return c == '\t' || c == '\u000B' || c == '\f' || c == '\n' || c == '\r' || c == '﻿' || c == ' '
                || c == ' ' || Character.getType(c) == Character.SPACE_SEPARATOR;
    }

    /** Adresse refusée par le serveur (5xx) ou illisible : inutile de réessayer. */
    static boolean permanent(Exception e) {
        if (e instanceof MailParseException) return true;
        List<Exception> causes = new ArrayList<>();
        if (e instanceof MailSendException m) causes.addAll(m.getFailedMessages().values());
        causes.add(e);
        for (Exception c : causes) {
            for (Throwable t = c; t != null; t = t.getCause()) {
                if (t instanceof AddressException) return true;
                if (t instanceof SendFailedException s && notEmpty(s.getInvalidAddresses()) && !notEmpty(s.getValidUnsentAddresses()))
                    return true;
            }
        }
        return false;
    }

    private static boolean notEmpty(Address[] a) {
        return a != null && a.length > 0;
    }

    /** Chaîne des causes, messages masqués (une réponse SMTP peut citer l'adresse refusée). */
    static String describe(Exception e) {
        StringBuilder out = new StringBuilder();
        List<Throwable> chain = new ArrayList<>();
        if (e instanceof MailSendException m && !m.getFailedMessages().isEmpty()) chain.addAll(m.getFailedMessages().values());
        else chain.add(e);
        for (Throwable root : chain) {
            int depth = 0;
            for (Throwable t = root; t != null && depth < 4; t = t.getCause(), depth++) {
                if (!out.isEmpty()) out.append(" ← ");
                out.append(t.getClass().getSimpleName());
                if (t.getMessage() != null) out.append(": ").append(Masking.emailsIn(header(t.getMessage())));
            }
        }
        return out.toString();
    }
}
