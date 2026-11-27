package com.freelancehub.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.net.ServerSocket;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.env.MockEnvironment;

/** Comportements de {@code sendMail()} : journal seul, échec explicite en production, anti-injection, échecs classés. */
class MailerTest {

    private GreenMail smtp;
    private int port;

    @BeforeEach
    void start() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        smtp = new GreenMail(new ServerSetup(port, "127.0.0.1", ServerSetup.PROTOCOL_SMTP));
        smtp.start();
    }

    @AfterEach
    void stop() {
        smtp.stop();
    }

    private JavaMailSender plainSender() {
        JavaMailSenderImpl s = new JavaMailSenderImpl();
        s.setHost("127.0.0.1");
        s.setPort(port);
        Properties p = new Properties();
        p.setProperty("mail.smtp.connectiontimeout", "2000");
        p.setProperty("mail.smtp.timeout", "2000");
        s.setJavaMailProperties(p);
        return s;
    }

    private static ObjectProvider<JavaMailSender> provider(JavaMailSender sender) {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        if (sender != null) beans.registerSingleton("sender", sender);
        return beans.getBeanProvider(JavaMailSender.class);
    }

    private static Mailer mailer(boolean enabled, String smtpUrl, JavaMailSender sender, String... profiles) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profiles);
        return new Mailer(new MailProperties(enabled, smtpUrl, MailProperties.DEFAULT_FROM, 2), provider(sender), env);
    }

    private static final Mail MAIL = new Mail("camille@example.com", "CRA octobre 2026 validé", "Bonjour,\n\nTexte é « » —");

    @Test
    void without_smtp_messages_are_only_logged_outside_production() {
        assertThat(mailer(true, "", null).send(MAIL)).isEqualTo(Mailer.Outcome.LOGGED);
        assertThat(mailer(true, null, null).mode()).startsWith("journal");
        // enabled=false (e2e) : journal seul même avec un SMTP configuré ; rien n'est remis.
        assertThat(mailer(false, "smtp://127.0.0.1:" + port, plainSender()).send(MAIL)).isEqualTo(Mailer.Outcome.LOGGED);
        assertThat(smtp.getReceivedMessages()).isEmpty();
    }

    @Test
    void production_without_smtp_is_an_explicit_failure() {
        Mailer prod = mailer(true, "", null, "prod");
        assertThat(prod.send(MAIL)).isEqualTo(Mailer.Outcome.FAILED);
        assertThat(prod.mode()).startsWith("aucun");
    }

    @Test
    void sends_utf8_text_and_strips_header_injection() throws Exception {
        Mailer mailer = mailer(true, "", plainSender());
        Mail injected = new Mail(" camille@example.com\r\n", "Objet\r\nBcc: pirate@example.com", MAIL.text());
        assertThat(mailer.send(injected)).isEqualTo(Mailer.Outcome.SENT);
        MimeMessage[] received = smtp.getReceivedMessages();
        assertThat(received).hasSize(1);
        assertThat(received[0].getSubject()).isEqualTo("Objet Bcc: pirate@example.com");
        assertThat(received[0].getAllRecipients()).extracting(Address::toString).containsExactly("camille@example.com");
        assertThat(received[0].getRecipients(Message.RecipientType.BCC)).isNull();
        assertThat(((String) received[0].getContent()).replace("\r\n", "\n")).isEqualTo(MAIL.text());
        assertThat(((InternetAddress) received[0].getFrom()[0]).getPersonal()).isEqualTo("Freelance Hub");
    }

    @Test
    void an_unreadable_address_is_dropped_and_an_unreachable_server_is_retried() {
        Mailer mailer = mailer(true, "", plainSender());
        assertThat(mailer.send(new Mail("pas une adresse", "Objet", "Texte"))).isEqualTo(Mailer.Outcome.REJECTED);
        smtp.stop();
        assertThat(mailer.send(MAIL)).isEqualTo(Mailer.Outcome.FAILED);
    }

    @Test
    void a_recipient_refused_by_the_server_is_permanent_and_logged_masked() throws Exception {
        Address bob = new InternetAddress("bob@example.com");
        SendFailedException refused = new SendFailedException("550 5.1.1 <bob@example.com>: Recipient address rejected",
                null, new Address[0], new Address[0], new Address[] {bob});
        MailSendException e = new MailSendException(Map.of(new Object(), refused));
        assertThat(Mailer.permanent(e)).isTrue();
        assertThat(Mailer.describe(e)).contains("b***@example.com").doesNotContain("bob@");
        SendFailedException later = new SendFailedException("452 4.2.2 Mailbox full", null, new Address[0],
                new Address[] {bob}, new Address[0]);
        assertThat(Mailer.permanent(new MailSendException(Map.of(new Object(), later)))).isFalse();
        assertThat(Mailer.permanent(new MailSendException("Mail server connection failed"))).isFalse();
    }

    @Test
    void addresses_inside_logged_text_are_masked() {
        assertThat(Masking.emailsIn("Refus de <bob.martin@example.com> et alice@x.fr."))
                .isEqualTo("Refus de <b***@example.com> et a***@x.fr.");
        assertThat(MAIL.toString()).doesNotContain("camille@");
    }
}
