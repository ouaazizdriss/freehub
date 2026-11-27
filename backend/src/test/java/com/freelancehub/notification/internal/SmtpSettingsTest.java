package com.freelancehub.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import jakarta.mail.Message;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** SMTP_URL lu comme {@code smtpOptions()} de notify.ts : ports par défaut, identifiants décodés, STARTTLS exigé, délais. */
class SmtpSettingsTest {

    @Test
    void smtps_is_implicit_tls_on_465_and_smtp_is_submission_on_587() {
        SmtpSettings tls = SmtpSettings.parse("smtps://user:pass@smtp.example.com");
        assertThat(tls.host()).isEqualTo("smtp.example.com");
        assertThat(tls.port()).isEqualTo(465);
        assertThat(tls.secure()).isTrue();
        SmtpSettings submission = SmtpSettings.parse(" SMTP://Relay.Example.com ");
        assertThat(submission.port()).isEqualTo(587);
        assertThat(submission.secure()).isFalse();
        assertThat(submission.host()).isEqualTo("relay.example.com");
        assertThat(submission.username()).isNull();
        assertThat(SmtpSettings.parse("smtp://relay.example.com:2525/ignored?x=1#y").port()).isEqualTo(2525);
        assertThat(SmtpSettings.parse("smtp://[::1]:25").host()).isEqualTo("::1");
    }

    @Test
    void credentials_are_decoded_like_decode_uri_component() {
        SmtpSettings s = SmtpSettings.parse("smtps://no-reply%40example.com:p%C3%A9ss+w%3Ard@smtp.example.com:465");
        assertThat(s.username()).isEqualTo("no-reply@example.com");
        assertThat(s.password()).isEqualTo("péss+w:rd"); // « + » n'est pas un espace
        // Comme l'analyseur WHATWG : identifiants jusqu'au dernier « @ », mot de passe après le premier « : ».
        SmtpSettings raw = SmtpSettings.parse("smtp://user:pa@ss:wo^rd@smtp.example.com");
        assertThat(raw.username()).isEqualTo("user");
        assertThat(raw.password()).isEqualTo("pa@ss:wo^rd");
        assertThat(raw.host()).isEqualTo("smtp.example.com");
        // Mot de passe sans nom d'utilisateur : pas d'authentification.
        assertThat(SmtpSettings.parse("smtp://:secret@smtp.example.com").username()).isNull();
    }

    @Test
    void invalid_urls_are_refused_without_echoing_the_value() {
        for (String bad : new String[] {"", "http://user:s3cr3t-value@x", "smtp://user:s3cr3t-value@", "smtp://x:99999",
                "smtp://x:2a5", "smtp://user:s3cr3t%zz@x", "smtp://user:%C3@x", "s3cr3t-value"}) {
            assertThatThrownBy(() -> SmtpSettings.parse(bad)).isInstanceOf(SmtpSettings.Invalid.class)
                    .hasMessageStartingWith("SMTP_URL illisible").hasMessageNotContaining("s3cr3t");
        }
    }

    @Test
    void starttls_is_required_on_submission_and_timeouts_are_short() {
        Properties smtp = SmtpSettings.parse("smtp://u:p@relay.example.com").javaMailProperties();
        assertThat(smtp).containsEntry("mail.smtp.starttls.enable", "true").containsEntry("mail.smtp.starttls.required", "true")
                .containsEntry("mail.smtp.ssl.enable", "false").containsEntry("mail.smtp.auth", "true")
                .containsEntry("mail.smtp.ssl.checkserveridentity", "true")
                .containsEntry("mail.smtp.connectiontimeout", "5000").containsEntry("mail.smtp.timeout", "10000")
                .containsEntry("mail.smtp.writetimeout", "10000");
        Properties smtps = SmtpSettings.parse("smtps://relay.example.com").javaMailProperties();
        assertThat(smtps).containsEntry("mail.smtp.ssl.enable", "true").containsEntry("mail.smtp.starttls.required", "false")
                .containsEntry("mail.smtp.auth", "false");
        JavaMailSenderImpl sender = SmtpSettings.parse("smtp://u%40x:p@relay.example.com:2525").sender();
        assertThat(sender.getHost()).isEqualTo("relay.example.com");
        assertThat(sender.getPort()).isEqualTo(2525);
        assertThat(sender.getUsername()).isEqualTo("u@x");
    }

    @Test
    void to_string_never_reveals_the_credentials() {
        assertThat(SmtpSettings.parse("smtps://someone:s3cr3t-value@smtp.example.com").toString())
                .doesNotContain("s3cr3t").doesNotContain("someone");
        assertThat(new MailProperties(true, "smtps://u:s3cr3t-value@x", MailProperties.DEFAULT_FROM, 2).toString())
                .doesNotContain("s3cr3t");
    }

    /** Pas d'envoi en clair : un serveur sans STARTTLS sur smtp:// est refusé, rien n'est remis. */
    @Test
    void a_server_without_starttls_is_refused() throws IOException, Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        GreenMail plain = new GreenMail(new ServerSetup(port, "127.0.0.1", ServerSetup.PROTOCOL_SMTP));
        plain.start();
        try {
            JavaMailSenderImpl sender = SmtpSettings.parse("smtp://127.0.0.1:" + port).sender();
            MimeMessage message = sender.createMimeMessage();
            message.setFrom(new InternetAddress("no-reply@freelancehub.local"));
            message.setRecipient(Message.RecipientType.TO, new InternetAddress("camille@example.com"));
            message.setSubject("Test", "UTF-8");
            message.setText("Corps", "UTF-8");
            assertThatThrownBy(() -> sender.send(message)).isInstanceOf(MailSendException.class);
            assertThat(plain.getReceivedMessages()).isEmpty();
        } finally {
            plain.stop();
        }
    }
}
