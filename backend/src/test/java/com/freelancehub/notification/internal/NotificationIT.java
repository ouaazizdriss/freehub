package com.freelancehub.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.freelancehub.absence.AbsenceEvents.AbsenceCancelled;
import com.freelancehub.absence.AbsenceEvents.AbsenceDeclared;
import com.freelancehub.absence.AbsenceEvents.Recipient;
import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.identity.IdentityEvents.AccountLinked;
import com.freelancehub.platform.FileStorage;
import com.freelancehub.shared.Ids;
import com.freelancehub.shared.Role;
import com.freelancehub.support.ApiTest;
import com.freelancehub.timesheet.TimesheetEvents.TimesheetRejected;
import com.freelancehub.timesheet.TimesheetEvents.TimesheetSubmitted;
import com.freelancehub.timesheet.TimesheetEvents.TimesheetValidated;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import com.jayway.jsonpath.JsonPath;
import jakarta.mail.Address;
import jakarta.mail.internet.MimeMessage;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.modulith.events.core.EventSerializer;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * E6 : e-mails après commit par le registre de publications, reprise après une panne SMTP (ENF-DISPO-04), relances
 * J-3 / retard sans doublon (ReminderLog) et verrous ShedLock. Serveur SMTP de test : GreenMail, arrêté puis relancé.
 * Reprise toutes les secondes, sans âge minimal, et relances sans planification (rejouées par date) pour le test.
 */
@TestPropertySource(properties = {
        "freelancehub.notification.enabled=true",
        "freelancehub.notification.reminders.enabled=true",
        "freelancehub.notification.reminders.cron=-",
        "freelancehub.notification.retry.interval=PT1S",
        "freelancehub.notification.retry.min-age=PT0S",
        "freelancehub.app-url=https://hub.example.test/",
        "freelancehub.mail.smtp-url=",
        "logging.level.com.icegreen.greenmail=WARN"})
@Import(NotificationIT.Smtp.class)
class NotificationIT extends ApiTest {

    static final int PORT = freePort();
    static final GreenMail SMTP = new GreenMail(new ServerSetup(PORT, "127.0.0.1", ServerSetup.PROTOCOL_SMTP));
    static final String APP = "https://hub.example.test";
    static final String[] MONTHS = {"janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre",
            "octobre", "novembre", "décembre"};

    @TestConfiguration(proxyBeanMethods = false)
    static class Smtp {
        /** Transport de test, en clair vers GreenMail (le transport réel exige STARTTLS : voir SmtpSettingsTest). */
        @Bean
        JavaMailSender greenMailSender() {
            JavaMailSenderImpl sender = new JavaMailSenderImpl();
            sender.setHost("127.0.0.1");
            sender.setPort(PORT);
            sender.setDefaultEncoding("UTF-8");
            Properties p = new Properties();
            p.setProperty("mail.smtp.connectiontimeout", "2000");
            p.setProperty("mail.smtp.timeout", "2000");
            sender.setJavaMailProperties(p);
            return sender;
        }
    }

    @Autowired ApplicationEventPublisher events;
    @Autowired PlatformTransactionManager txm;
    @Autowired Reminders reminders;
    @Autowired EventSerializer serializer;
    @Autowired FileStorage storage;

    private static int freePort() {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeAll
    static void startSmtp() {
        SMTP.start();
    }

    @AfterAll
    static void stopSmtp() {
        SMTP.stop();
    }

    @BeforeEach
    void smtpUp() {
        if (!SMTP.isRunning()) SMTP.start();
    }

    // ---------- Outils ----------

    private String email(String userId) {
        return jdbc.sql("SELECT email FROM \"User\" WHERE id = :id").param("id", userId).query(String.class).single();
    }

    private static List<String> recipients(MimeMessage m) {
        try {
            Address[] all = m.getAllRecipients();
            return all == null ? List.of() : Arrays.stream(all).map(Address::toString).toList();
        } catch (jakarta.mail.MessagingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<MimeMessage> mailsTo(String address) {
        return Arrays.stream(SMTP.getReceivedMessages()).filter(m -> recipients(m).contains(address)).toList();
    }

    private static List<MimeMessage> awaitMails(String address, int count) {
        await().atMost(Duration.ofSeconds(30)).until(() -> mailsTo(address).size() >= count);
        return mailsTo(address);
    }

    private static String subject(MimeMessage m) throws Exception {
        return m.getSubject();
    }

    /** Texte décodé, fins de ligne SMTP (CRLF) ramenées à LF comme dans le modèle. */
    private static String text(MimeMessage m) throws Exception {
        return ((String) m.getContent()).replace("\r\n", "\n");
    }

    /** Publications d'une écoute pour un événement donné (identifiant contenu dans l'événement sérialisé). */
    private int publications(String listenerId, String eventKey) {
        return jdbc.sql("SELECT count(*) FROM event_publication WHERE listener_id = :l AND strpos(serialized_event, :k) > 0")
                .param("l", listenerId).param("k", eventKey).query(Integer.class).single();
    }

    private void awaitNoPublication() {
        await().atMost(Duration.ofSeconds(30))
                .until(() -> jdbc.sql("SELECT count(*) FROM event_publication").query(Integer.class).single() == 0);
    }

    /** Formats attendus écrits indépendamment du code testé (le golden test couvre la parité avec Intl). */
    private static String longDate(LocalDate d) {
        return d.getDayOfMonth() + " " + MONTHS[d.getMonthValue() - 1];
    }

    private static String month(YearMonth m) {
        return MONTHS[m.getMonthValue() - 1] + " " + m.getYear();
    }

    // ---------- E-mails des actions ----------

    @Test
    void absence_declared_then_cancelled_mails_each_manager_after_commit() throws Exception {
        LocalDate today = BusinessCalendar.today();
        String mehdi = userWith(Role.MANAGER, "Mehdi Tazi");
        String salma = userWith(Role.MANAGER, "Salma Berrada");
        String user = userWith(Role.FREELANCE, "Camille Rey");
        String f = fx.freelancer(user);
        String span0 = today.minusYears(1).toString(), span1 = today.plusYears(1).toString();
        fx.contract(f, fx.mission("Refonte", mehdi, "MA", span0, span1), 60000, span0, span1);
        fx.contract(f, fx.mission("Data", salma, "FR", span0, span1), 60000, span0, span1);
        LocalDate start = today.plusDays(10), end = today.plusDays(12);

        String res = mvc.perform(json(user, post("/api/absences"),
                        "{\"kind\":\"LEAVE\",\"start\":\"%s\",\"end\":\"%s\",\"comment\":null}".formatted(start, end)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.managers.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        String period = "Congé du " + longDate(start) + " au " + longDate(end);
        for (String[] m : new String[][] {{mehdi, "Mehdi Tazi"}, {salma, "Salma Berrada"}}) {
            MimeMessage mail = awaitMails(email(m[0]), 1).getFirst();
            assertThat(subject(mail)).isEqualTo("Absence déclarée : Camille Rey");
            assertThat(text(mail)).isEqualTo("Bonjour " + m[1] + ",\n\nCamille Rey a déclaré : " + period
                    + ".\nPlan de charge : " + APP + "/absences\n\n— Freelance Hub");
        }

        mvc.perform(as(user, delete("/api/absences/" + JsonPath.read(res, "$.id")))).andExpect(status().isOk());
        MimeMessage cancelled = awaitMails(email(mehdi), 2).get(1);
        assertThat(subject(cancelled)).isEqualTo("Absence annulée : Camille Rey");
        assertThat(text(cancelled)).isEqualTo("Bonjour Mehdi Tazi,\n\nL'absence de Camille Rey (" + period
                + ") a été annulée.\nPlan de charge : " + APP + "/absences\n\n— Freelance Hub");
        awaitMails(email(salma), 2);
        awaitNoPublication(); // terminées puis supprimées (completion-mode: delete)
    }

    @Test
    void account_linked_mails_the_holder_after_commit_only() throws Exception {
        String user = userWith(Role.MANAGER, "Inès Lahlou");
        TransactionTemplate tx = new TransactionTemplate(txm);
        // Liaison annulée : aucun e-mail.
        tx.executeWithoutResult(s -> {
            events.publishEvent(new AccountLinked(user));
            s.setRollbackOnly();
        });
        tx.executeWithoutResult(s -> events.publishEvent(new AccountLinked(user)));
        MimeMessage mail = awaitMails(email(user), 1).getFirst();
        assertThat(subject(mail)).isEqualTo("Votre compte Freelance Hub a été associé à votre identité Microsoft");
        assertThat(text(mail)).isEqualTo("Bonjour Inès Lahlou,\n\nVotre compte Freelance Hub vient d'être associé à votre identité "
                + "Microsoft. Si vous n'êtes pas à l'origine de cette connexion, prévenez immédiatement l'administrateur.\n\n— Freelance Hub");
        awaitNoPublication();
        assertThat(mailsTo(email(user))).hasSize(1);
    }

    /** Freelance avec signature, mission, BC et contrat couvrant le mois ; renvoie {userId, poId}. */
    private String[] timesheetSetup(String managerId, String name, YearMonth month) {
        String user = userWith(Role.FREELANCE, name);
        String f = fx.freelancer(user);
        String start = month.minusMonths(6).atDay(1).toString(), end = month.plusMonths(6).atEndOfMonth().toString();
        String mission = fx.mission("Refonte SI", managerId, "MA", start, end);
        String po = fx.purchaseOrder(mission, "PO-" + Ids.newId().substring(28), 200, start, end);
        fx.contract(f, mission, 65000, start, end);
        String key = FileStorage.newKey("signatures", "png");
        storage.put(key, new byte[] {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3});
        jdbc.sql("INSERT INTO \"Signature\" (id, \"freelancerId\", \"fileKey\", \"mimeType\") VALUES (:id, :f, :k, 'image/png')")
                .param("id", Ids.newId()).param("f", f).param("k", key).update();
        return new String[] {user, po};
    }

    private String fullMonth(String po, YearMonth month, Integer version) {
        List<String> items = new ArrayList<>();
        for (LocalDate d : BusinessCalendar.workingDays(month, java.util.Set.of()))
            items.add("{\"date\":\"" + d + "\",\"workHalfDays\":2,\"absenceHalfDays\":0,\"half\":null,\"overtimeHours\":0,"
                    + "\"onCall\":false,\"comment\":null,\"exceptionReason\":null}");
        return "{\"poId\":\"" + po + "\",\"month\":\"" + month + "\",\"version\":" + version + ",\"days\":[" + String.join(",", items) + "]}";
    }

    private String submit(String user, String po, YearMonth month, int version) throws Exception {
        mvc.perform(json(user, post("/api/timesheets/submit"), "{\"poId\":\"" + po + "\",\"month\":\"" + month
                + "\",\"version\":" + version + "}")).andExpect(status().isOk());
        return jdbc.sql("SELECT id FROM \"Timesheet\" WHERE \"purchaseOrderId\" = :po").param("po", po).query(String.class).single();
    }

    @Test
    void submission_correction_and_validation_mail_the_manager_then_the_freelancer() throws Exception {
        YearMonth month = YearMonth.from(BusinessCalendar.today()).minusMonths(2);
        String manager = userWith(Role.MANAGER, "Mehdi Tazi");
        String[] setup = timesheetSetup(manager, "Camille Rey", month);
        String user = setup[0], po = setup[1];
        String label = month(month);

        mvc.perform(json(user, put("/api/timesheets/draft"), fullMonth(po, month, null))).andExpect(status().isOk());
        String id = submit(user, po, month, 1);
        MimeMessage submitted = awaitMails(email(manager), 1).getFirst();
        assertThat(subject(submitted)).isEqualTo("CRA " + label + " de Camille Rey à valider");
        assertThat(text(submitted)).isEqualTo("Bonjour Mehdi Tazi,\n\nCamille Rey a soumis son CRA de " + label
                + " (Refonte SI).\nFile de validation : " + APP + "/validation\n\n— Freelance Hub");

        String reason = "Merci de corriger le 3 : « astreinte » manquante.";
        mvc.perform(json(manager, post("/api/timesheets/" + id + "/decision"),
                "{\"kind\":\"REJECT\",\"reason\":\"" + reason + "\"}").header("If-Match", "\"2\"")).andExpect(status().isOk());
        MimeMessage rejected = awaitMails(email(user), 1).getFirst();
        assertThat(subject(rejected)).isEqualTo("CRA " + label + " : correction demandée");
        assertThat(text(rejected)).isEqualTo("Bonjour Camille Rey,\n\nMehdi Tazi demande une correction de votre CRA de "
                + label + " (Refonte SI) :\n\n« " + reason + " »\n\nCorrigez puis soumettez à nouveau : " + APP
                + "/cra\n\n— Freelance Hub");

        mvc.perform(json(user, put("/api/timesheets/draft"), fullMonth(po, month, 3))).andExpect(status().isOk());
        submit(user, po, month, 4);
        awaitMails(email(manager), 2);
        mvc.perform(json(manager, post("/api/timesheets/" + id + "/decision"), "{\"kind\":\"VALIDATE\"}")
                .header("If-Match", "\"5\"")).andExpect(status().isOk());
        MimeMessage validated = awaitMails(email(user), 2).get(1);
        assertThat(subject(validated)).isEqualTo("CRA " + label + " validé");
        assertThat(text(validated)).isEqualTo("Bonjour Camille Rey,\n\nVotre CRA de " + label
                + " (Refonte SI) a été validé par Mehdi Tazi.\nConsultez-le dans Freelance Hub : " + APP + "/cra\n\n— Freelance Hub");
        awaitNoPublication();
    }

    @Test
    void nothing_is_sent_before_commit_nor_for_a_rolled_back_transaction() throws Exception {
        String actor = userWith(Role.FREELANCE, "Camille Rey");
        String f = fx.freelancer(actor);
        LocalDate d = BusinessCalendar.today().plusDays(20);
        TransactionTemplate tx = new TransactionTemplate(txm);
        AbsenceDeclared rolledBack = new AbsenceDeclared(actor, "abs-" + Ids.newId(), f, "Camille Rey", "SICK", d, d,
                List.of(new Recipient("Annulé", "rollback@test.local")));
        tx.executeWithoutResult(status -> {
            events.publishEvent(rolledBack);
            // Publication enregistrée dans la transaction de l'émetteur (G-01)…
            assertThat(publications("notification.absence-declared", rolledBack.absenceId())).isEqualTo(1);
            status.setRollbackOnly();
        });
        // … et annulée avec elle : pas d'écoute, pas d'e-mail.
        assertThat(publications("notification.absence-declared", rolledBack.absenceId())).isZero();

        AbsenceDeclared committed = new AbsenceDeclared(actor, "abs-" + Ids.newId(), f, "Camille Rey", "SICK", d, d,
                List.of(new Recipient("Validé", "commit@test.local")));
        tx.executeWithoutResult(status -> {
            events.publishEvent(committed);
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            assertThat(mailsTo("commit@test.local")).as("rien avant le commit").isEmpty();
        });
        assertThat(text(awaitMails("commit@test.local", 1).getFirst())).startsWith("Bonjour Validé,\n\nCamille Rey a déclaré : Arrêt maladie du ");
        awaitNoPublication();
        assertThat(mailsTo("rollback@test.local")).isEmpty();
    }

    /** ENF-DISPO-04 : SMTP coupé pendant une soumission ; la soumission aboutit, l'e-mail part au retour du service. */
    @Test
    void an_smtp_outage_keeps_the_submission_and_the_mail_leaves_when_the_server_is_back() throws Exception {
        YearMonth month = YearMonth.from(BusinessCalendar.today()).minusMonths(3);
        String manager = userWith(Role.MANAGER, "Salma Berrada");
        String[] setup = timesheetSetup(manager, "Yanis Alaoui", month);
        mvc.perform(json(setup[0], put("/api/timesheets/draft"), fullMonth(setup[1], month, null))).andExpect(status().isOk());

        SMTP.stop();
        String id = submit(setup[0], setup[1], month, 1);
        assertThat(jdbc.sql("SELECT status::text FROM \"Timesheet\" WHERE id = :id").param("id", id).query(String.class).single())
                .isEqualTo("SUBMITTED");
        // Publication en échec, resoumise (au moins une nouvelle tentative : 2) tant que le serveur est arrêté.
        await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.sql("""
                SELECT coalesce(max(completion_attempts), 0) FROM event_publication
                 WHERE listener_id = 'notification.timesheet-submitted' AND strpos(serialized_event, :id) > 0
                """).param("id", id).query(Integer.class).single() >= 2);
        assertThat(mailsTo(email(manager))).isEmpty();

        SMTP.start();
        MimeMessage mail = awaitMails(email(manager), 1).getFirst();
        assertThat(subject(mail)).isEqualTo("CRA " + month(month) + " de Yanis Alaoui à valider");
        awaitNoPublication();
        assertThat(mailsTo(email(manager))).hasSize(1);
    }

    // ---------- Relances ----------

    private int reminderLogs(String freelancerId, String kind) {
        return jdbc.sql("SELECT count(*) FROM \"ReminderLog\" WHERE \"freelancerId\" = :f AND kind = :k AND month = DATE '2035-03-01'")
                .param("f", freelancerId).param("k", kind).query(Integer.class).single();
    }

    @Test
    void reminders_j3_then_late_once_per_freelancer_and_released_on_failure() throws Exception {
        String manager = userWith(Role.MANAGER, "Mehdi Tazi");
        String mission = fx.mission("Relances", manager, "MA", "2035-01-01", "2035-12-31");
        String po = fx.purchaseOrder(mission, "PO-R-" + Ids.newId().substring(28), 400, "2035-01-01", "2035-12-31");
        String[] users = new String[4], freelancers = new String[4], contracts = new String[4];
        String[] names = {"Alice Martin", "Bruno Petit", "Chloé Roux", "David Leroy"};
        for (int i = 0; i < 4; i++) {
            users[i] = userWith(Role.FREELANCE, names[i]);
            freelancers[i] = fx.freelancer(users[i]);
            contracts[i] = fx.contract(freelancers[i], mission, 50000, "2035-01-01", "2035-12-31");
        }
        // Bruno a soumis ; Chloé est désactivée ; David n'a qu'un brouillon (toujours à déposer).
        fx.submittedTimesheet(freelancers[1], po, contracts[1], "2035-03-01", 40);
        jdbc.sql("UPDATE \"User\" SET active = false WHERE id = :id").param("id", users[2]).update();
        jdbc.sql("""
                INSERT INTO "Timesheet" (id, "freelancerId", "purchaseOrderId", "contractId", month, "updatedAt")
                VALUES (:id, :f, :p, :c, DATE '2035-03-01', now())
                """).param("id", Ids.newId()).param("f", freelancers[3]).param("p", po).param("c", contracts[3]).update();

        assertThat(reminders.run(LocalDate.parse("2035-04-10"))).extracting(Reminders.Result::kind, Reminders.Result::sent)
                .containsExactly(null, 0);

        Reminders.Result j3 = reminders.run(LocalDate.parse("2035-04-02"));
        assertThat(j3.kind()).isEqualTo("J-3");
        assertThat(j3.period()).isEqualTo(YearMonth.of(2035, 3));
        assertThat(j3.sent()).isEqualTo(2);
        MimeMessage alice = awaitMails(email(users[0]), 1).getFirst();
        assertThat(subject(alice)).isEqualTo("Rappel : CRA mars 2035 à déposer avant le 5 avril");
        assertThat(text(alice)).isEqualTo("Bonjour Alice Martin,\n\nVotre CRA de mars 2035 est à déposer avant le 5 avril."
                + "\nSaisir et soumettre : " + APP + "/cra\n\n— Freelance Hub");
        awaitMails(email(users[3]), 1);
        assertThat(mailsTo(email(users[1]))).isEmpty();
        assertThat(mailsTo(email(users[2]))).isEmpty();
        assertThat(reminderLogs(freelancers[0], "J-3")).isEqualTo(1);
        assertThat(reminderLogs(freelancers[1], "J-3")).isZero();

        // Même journée rejouée (chevauchement, second planificateur) : aucun doublon.
        assertThat(reminders.run(LocalDate.parse("2035-04-02")).sent()).isZero();
        assertThat(mailsTo(email(users[0]))).hasSize(1);

        // Retard avec le SMTP coupé : rien n'est envoyé, les réservations sont retirées…
        SMTP.stop();
        Reminders.Result failed = reminders.run(LocalDate.parse("2035-04-06"));
        assertThat(failed.kind()).isEqualTo("LATE");
        assertThat(failed.sent()).isZero();
        assertThat(reminderLogs(freelancers[0], "LATE")).isZero();
        // … et une nouvelle exécution réessaie au retour du service.
        SMTP.start();
        assertThat(reminders.run(LocalDate.parse("2035-04-06")).sent()).isEqualTo(2);
        MimeMessage late = awaitMails(email(users[0]), 1).getFirst();
        assertThat(subject(late)).isEqualTo("CRA mars 2035 en retard");
        assertThat(text(late)).isEqualTo("Bonjour Alice Martin,\n\nL'échéance du 5 avril est passée et votre CRA de mars 2035 "
                + "n'a pas été soumis.\nMerci de le déposer au plus vite : " + APP + "/cra\n\n— Freelance Hub");
        assertThat(reminderLogs(freelancers[0], "LATE")).isEqualTo(1);
    }

    // ---------- Infrastructure ----------

    @Test
    void shedlock_table_exists_and_the_retry_task_takes_its_lock() {
        assertThat(jdbc.sql("SELECT to_regclass('public.shedlock') IS NOT NULL").query(Boolean.class).single()).isTrue();
        await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.sql("SELECT count(*) FROM shedlock WHERE name = 'notification-retry'")
                .query(Integer.class).single() == 1);
    }

    /** Une publication reprise est relue depuis la base : chaque événement écouté doit survivre à l'aller-retour JSON. */
    @Test
    void every_listened_event_survives_the_registry_serialization() {
        LocalDate d = LocalDate.of(2026, 12, 1);
        List<Object> all = List.of(
                new AbsenceDeclared("u", "a", "f", "Camille Rey", "LEAVE", d, d.plusDays(2), List.of(new Recipient("M", "m@x.fr"))),
                new AbsenceCancelled("u", "a", "f", "Camille Rey", "SICK", d, d, List.of()),
                new TimesheetSubmitted("u", "t", "f", "p", YearMonth.of(2026, 11), 40, 2, 3, 1, 1300000L, 65000, 9000, 15000, "DRAFT"),
                new TimesheetValidated("u", "t", "f"),
                new TimesheetRejected("u", "t", "f", "Motif « long » é"));
        for (Object event : all)
            assertThat(serializer.deserialize(serializer.serialize(event), event.getClass())).isEqualTo(event);
    }
}
