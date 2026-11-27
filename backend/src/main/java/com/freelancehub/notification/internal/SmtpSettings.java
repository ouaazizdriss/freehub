package com.freelancehub.notification.internal;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Properties;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/**
 * Transport SMTP décrit par {@code SMTP_URL} (portage de {@code smtpOptions()} de {@code src/lib/notify.ts}) :
 * {@code smtps://} = TLS implicite (465 par défaut) ; {@code smtp://} = port de soumission (587 par défaut) avec
 * STARTTLS exigé, jamais d'envoi en clair. Identifiants décodés comme {@code decodeURIComponent} ; délais courts
 * (connexion 5 s, lecture et écriture 10 s ; JavaMail n'a pas de délai d'accueil distinct, l'accueil du serveur est
 * lu avec le délai de lecture). Ni l'URL ni le mot de passe n'apparaissent dans un message ou une trace.
 */
record SmtpSettings(String host, int port, boolean secure, String username, String password) {

    static final int CONNECTION_TIMEOUT_MS = 5_000;
    static final int SOCKET_TIMEOUT_MS = 10_000;

    /** Erreur de configuration, sans la valeur lue (elle contient le mot de passe). */
    static final class Invalid extends IllegalStateException {
        Invalid(String reason) {
            super("SMTP_URL illisible : " + reason);
        }
    }

    static SmtpSettings parse(String raw) {
        String url = raw == null ? "" : raw.strip();
        int colon = url.indexOf("://");
        if (colon < 0) throw new Invalid("schéma smtp:// ou smtps:// attendu");
        String scheme = url.substring(0, colon).toLowerCase(Locale.ROOT);
        if (!scheme.equals("smtp") && !scheme.equals("smtps")) throw new Invalid("schéma smtp:// ou smtps:// attendu");
        boolean secure = scheme.equals("smtps");
        String rest = url.substring(colon + 3);
        int end = rest.length();
        for (char c : new char[] {'/', '?', '#'}) {
            int i = rest.indexOf(c);
            if (i >= 0 && i < end) end = i;
        }
        String authority = rest.substring(0, end);
        // Comme l'analyseur d'URL WHATWG : les identifiants s'arrêtent au dernier « @ », le nom au premier « : ».
        int at = authority.lastIndexOf('@');
        String userInfo = at >= 0 ? authority.substring(0, at) : "";
        String hostPort = at >= 0 ? authority.substring(at + 1) : authority;
        String host;
        String portText;
        if (hostPort.startsWith("[")) {
            int close = hostPort.indexOf(']');
            if (close < 0) throw new Invalid("hôte invalide");
            host = hostPort.substring(1, close);
            String after = hostPort.substring(close + 1);
            if (!after.isEmpty() && !after.startsWith(":")) throw new Invalid("hôte invalide");
            portText = after.isEmpty() ? "" : after.substring(1);
        } else {
            int sep = hostPort.lastIndexOf(':');
            host = sep >= 0 ? hostPort.substring(0, sep) : hostPort;
            portText = sep >= 0 ? hostPort.substring(sep + 1) : "";
        }
        if (host.isEmpty()) throw new Invalid("hôte absent");
        int port;
        if (portText.isEmpty()) port = secure ? 465 : 587;
        else {
            if (!portText.chars().allMatch(Character::isDigit) || portText.length() > 5) throw new Invalid("port invalide");
            port = Integer.parseInt(portText);
            if (port > 65535) throw new Invalid("port invalide");
        }
        int sep = userInfo.indexOf(':');
        String user = decode(sep >= 0 ? userInfo.substring(0, sep) : userInfo);
        String pass = decode(sep >= 0 ? userInfo.substring(sep + 1) : "");
        // Sans nom d'utilisateur, pas d'authentification (comme `auth: url.username ? … : undefined`).
        return new SmtpSettings(host.toLowerCase(Locale.ROOT), port, secure, user.isEmpty() ? null : user,
                user.isEmpty() ? null : pass);
    }

    /** {@code decodeURIComponent} : séquences %XX en UTF-8, « + » conservé ; séquence invalide refusée. */
    static String decode(String s) {
        if (s.indexOf('%') < 0) return s;
        StringBuilder out = new StringBuilder();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '%') {
                if (i + 2 >= s.length()) throw new Invalid("identifiants mal encodés");
                int hi = Character.digit(s.charAt(i + 1), 16), lo = Character.digit(s.charAt(i + 2), 16);
                if (hi < 0 || lo < 0) throw new Invalid("identifiants mal encodés");
                bytes.write(hi * 16 + lo);
                i += 3;
                continue;
            }
            flush(bytes, out);
            out.append(c);
            i++;
        }
        flush(bytes, out);
        return out.toString();
    }

    private static void flush(ByteArrayOutputStream bytes, StringBuilder out) {
        if (bytes.size() == 0) return;
        try {
            out.append(StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())));
        } catch (CharacterCodingException e) {
            throw new Invalid("identifiants mal encodés");
        }
        bytes.reset();
    }

    /** Propriétés JavaMail équivalentes aux options nodemailer (secure, requireTLS, délais). */
    Properties javaMailProperties() {
        Properties p = new Properties();
        p.setProperty("mail.transport.protocol", "smtp");
        p.setProperty("mail.smtp.auth", Boolean.toString(username != null));
        p.setProperty("mail.smtp.ssl.enable", Boolean.toString(secure));
        p.setProperty("mail.smtp.starttls.enable", Boolean.toString(!secure));
        p.setProperty("mail.smtp.starttls.required", Boolean.toString(!secure));
        // Certificat et nom d'hôte vérifiés (comme Node : rejectUnauthorized + checkServerIdentity).
        p.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        p.setProperty("mail.smtp.connectiontimeout", Integer.toString(CONNECTION_TIMEOUT_MS));
        p.setProperty("mail.smtp.timeout", Integer.toString(SOCKET_TIMEOUT_MS));
        p.setProperty("mail.smtp.writetimeout", Integer.toString(SOCKET_TIMEOUT_MS));
        return p;
    }

    JavaMailSenderImpl sender() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        sender.setProtocol("smtp");
        sender.setDefaultEncoding("UTF-8");
        if (username != null) {
            sender.setUsername(username);
            sender.setPassword(password);
        }
        sender.setJavaMailProperties(javaMailProperties());
        return sender;
    }

    /** Jamais le mot de passe ni le nom d'utilisateur (invariant 10). */
    @Override
    public String toString() {
        return "SmtpSettings[host=" + host + ", port=" + port + ", secure=" + secure + ", auth=" + (username != null) + "]";
    }
}
