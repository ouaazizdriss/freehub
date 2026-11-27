package com.freelancehub.platform.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.freelancehub.FreelanceHubApplication;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Contrôles de démarrage, sur l'application complète (aucune base n'est nécessaire : elles échouent avant).
 * <ul>
 *   <li>E8-SEC-01 : sous le profil prod, une configuration refusée (y compris un secret de jetons locaux, ou une base
 *       injoignable) arrête le démarrage <b>avant</b> que le serveur web n'accepte une connexion : aucun événement de
 *       démarrage du serveur, et aucune connexion TCP acceptée sur son port pendant toute la tentative ;</li>
 *   <li>E8-SEC-06 : les tâches migrate et retention refusent une base distante sans TLS avant toute connexion.</li>
 * </ul>
 */
class StartupChecksTest {

    private static final String TENANT = "11111111-2222-3333-4444-555555555555";

    /** Port libre au moment de l'appel, sur l'interface locale. */
    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    /** Configuration de production complète et valide ; base locale fermée (port sans serveur), Flyway coupé. */
    private static Map<String, String> production(int httpPort, int closedDatabasePort) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("spring.profiles.active", "prod");
        p.put("server.port", String.valueOf(httpPort));
        p.put("server.address", "127.0.0.1");
        p.put("spring.flyway.enabled", "false");
        p.put("spring.modulith.events.jdbc.schema-initialization.enabled", "false"); // comme application.yml
        p.put("spring.datasource.url", "jdbc:postgresql://127.0.0.1:" + closedDatabasePort + "/freelancehub");
        p.put("spring.datasource.username", "fh_app");
        p.put("spring.datasource.password", "jamais-utilise");
        p.put("freelancehub.auth.dev-token-secret", "");
        p.put("freelancehub.auth-code.secret", "s".repeat(40));
        p.put("freelancehub.app-url", "https://hub.example.test");
        p.put("freelancehub.mail.smtp-url", "smtps://mailer.example.invalid:465");
        p.put("freelancehub.notification.enabled", "true");
        p.put("freelancehub.notification.reminders.enabled", "true");
        p.put("freelancehub.auth.entra.tenant-id", TENANT);
        p.put("freelancehub.auth.entra.audience", "api://freelance-hub");
        p.put("freelancehub.auth.entra.web-client-id", "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        p.put("freelancehub.auth.entra.service-role", "FreelanceHub.Service");
        return p;
    }

    private static String[] args(Map<String, String> properties) {
        return properties.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
    }

    /** Résultat d'une tentative de démarrage : erreur, serveur web démarré ou non, connexions acceptées sur son port. */
    record Attempt(Throwable failure, boolean webServerStarted, int acceptedConnections) {}

    /**
     * Démarre l'application pendant qu'une sonde tente sans cesse de se connecter au port HTTP ; contexte fermé s'il a
     * démarré (le test échoue alors).
     */
    private static Attempt start(Map<String, String> properties) throws Exception {
        int port = Integer.parseInt(properties.getOrDefault("server.port", "0"));
        AtomicBoolean started = new AtomicBoolean();
        AtomicBoolean probing = new AtomicBoolean(true);
        AtomicInteger accepted = new AtomicInteger();
        Thread probe = Thread.ofPlatform().daemon().start(() -> {
            while (probing.get() && port > 0) {
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress("127.0.0.1", port), 50);
                    accepted.incrementAndGet();
                } catch (IOException refused) {
                    // port fermé : attendu
                }
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        SpringApplication app = new SpringApplication(FreelanceHubApplication.class);
        app.addListeners((ApplicationListener<WebServerInitializedEvent>) e -> started.set(true));
        List<ConfigurableApplicationContext> contexts = new ArrayList<>();
        Throwable failure = catchThrowable(() -> contexts.add(app.run(args(properties))));
        probing.set(false);
        probe.join(2_000);
        contexts.forEach(ConfigurableApplicationContext::close);
        return new Attempt(failure, started.get(), accepted.get());
    }

    private static String messages(Throwable t) {
        StringBuilder all = new StringBuilder();
        for (Throwable c = t; c != null; c = c.getCause()) all.append(c.getMessage()).append('\n');
        return all.toString();
    }

    @Test
    void refused_production_configuration_stops_before_the_web_server_accepts_connections() throws Exception {
        Map<String, String> p = production(freePort(), freePort());
        p.put("freelancehub.app-url", "http://hub.example.test");
        Attempt attempt = start(p);
        assertThat(attempt.failure()).as("démarrage refusé").isNotNull();
        assertThat(messages(attempt.failure())).contains("Configuration de production invalide").contains("freelancehub.app-url");
        assertThat(attempt.webServerStarted()).as("serveur web jamais démarré").isFalse();
        assertThat(attempt.acceptedConnections()).as("aucune connexion acceptée pendant le démarrage").isZero();
    }

    @Test
    void development_token_secret_under_prod_fails_before_any_http_response() throws Exception {
        Map<String, String> p = production(freePort(), freePort());
        p.put("freelancehub.auth.dev-token-secret", "e2e-dev-token-secret-0123456789-abcdefghij");
        Attempt attempt = start(p);
        assertThat(attempt.failure()).isNotNull();
        assertThat(messages(attempt.failure())).contains("dev-token-secret").doesNotContain("e2e-dev-token-secret");
        assertThat(attempt.webServerStarted()).isFalse();
        assertThat(attempt.acceptedConnections()).isZero();
    }

    @Test
    void unreachable_database_fails_closed_in_production() throws Exception {
        Attempt attempt = start(production(freePort(), freePort()));
        assertThat(attempt.failure()).as("base injoignable : démarrage refusé").isNotNull();
        assertThat(messages(attempt.failure())).contains("base injoignable au démarrage").doesNotContain("jamais-utilise");
        assertThat(attempt.webServerStarted()).isFalse();
        assertThat(attempt.acceptedConnections()).isZero();
    }

    // ---------- E8-SEC-06 : tâches d'exploitation ----------

    @Test
    void migrate_task_refuses_a_remote_database_without_tls_before_connecting() throws Exception {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("spring.profiles.active", "migrate");
        p.put("spring.datasource.url", "jdbc:postgresql://db.example.invalid:5432/freelancehub");
        p.put("spring.datasource.username", "fh_migrator");
        p.put("spring.datasource.password", "jamais-utilise");
        Attempt attempt = start(p);
        assertThat(attempt.failure()).isNotNull();
        // Refus par la règle sslmode, et non par un échec de connexion (hôte inexistant) : aucune connexion tentée.
        assertThat(messages(attempt.failure())).contains("Configuration de la tâche invalide")
                .contains("spring.datasource.url (DATABASE_URL) vers un hôte distant sans sslmode")
                .doesNotContain("db.example.invalid").doesNotContain("jamais-utilise");
    }

    @Test
    void retention_task_refuses_a_remote_purge_database_without_tls() throws Exception {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("spring.profiles.active", "retention");
        p.put("spring.datasource.url", "jdbc:postgresql://localhost:5432/freelancehub");
        p.put("freelancehub.retention.datasource.url", "jdbc:postgresql://db.example.invalid:5432/freelancehub?sslmode=disable");
        p.put("freelancehub.retention.datasource.username", "fh_retention");
        p.put("freelancehub.retention.datasource.password", "jamais-utilise");
        Attempt attempt = start(p);
        assertThat(attempt.failure()).isNotNull();
        assertThat(messages(attempt.failure()))
                .contains("freelancehub.retention.datasource.url (RETENTION_DATABASE_URL) vers un hôte distant sans sslmode")
                .doesNotContain("spring.datasource.url (DATABASE_URL)");
    }

    @Test
    void task_database_rule_matches_production() {
        Map<String, String> env = new java.util.HashMap<>();
        java.util.function.Function<String, String> read = k -> env.getOrDefault(k, "");
        env.put("spring.datasource.url", "jdbc:postgresql://localhost:5433/freelancehub");
        assertThat(TaskDatabaseChecks.problems(false, read)).as("hôte local").isEmpty();
        env.put("spring.datasource.url", "jdbc:postgresql://db.internal:5432/fh");
        assertThat(TaskDatabaseChecks.problems(false, read)).singleElement().asString().contains("DATABASE_URL");
        env.put("spring.datasource.url", "jdbc:postgresql://db.internal:5432/fh?sslmode=verify-full");
        assertThat(TaskDatabaseChecks.problems(false, read)).isEmpty();
        // Purge : sa propre adresse, si elle est renseignée ; ignorée par la tâche migrate.
        env.put("freelancehub.retention.datasource.url", "jdbc:postgresql://purge.internal:5432/fh");
        assertThat(TaskDatabaseChecks.problems(false, read)).isEmpty();
        assertThat(TaskDatabaseChecks.problems(true, read)).singleElement().asString().contains("RETENTION_DATABASE_URL");
        env.put("freelancehub.retention.datasource.url", "jdbc:postgresql://purge.internal:5432/fh?sslmode=require");
        assertThat(TaskDatabaseChecks.problems(true, read)).isEmpty();
        // Réseau privé de confiance déclaré : même échappatoire qu'en production.
        env.put("spring.datasource.url", "jdbc:postgresql://10.0.0.5/fh");
        env.put("freelancehub.retention.datasource.url", "jdbc:postgresql://10.0.0.6/fh");
        assertThat(TaskDatabaseChecks.problems(true, read)).hasSize(2);
        env.put("freelancehub.database.allow-plaintext", "true");
        assertThat(TaskDatabaseChecks.problems(true, read)).isEmpty();
    }
}
