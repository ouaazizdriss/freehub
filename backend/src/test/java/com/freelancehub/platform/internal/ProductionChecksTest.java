package com.freelancehub.platform.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class ProductionChecksTest {

    @Test
    void remote_database_requires_tls() {
        assertThat(ProductionChecks.databaseTransportProblem("jdbc:postgresql://db.example.com:5432/fh", false)).isNotNull();
        assertThat(ProductionChecks.databaseTransportProblem("jdbc:postgresql://db.example.com:5432/fh?sslmode=disable", false)).isNotNull();
        assertThat(ProductionChecks.databaseTransportProblem("jdbc:postgresql://db.example.com:5432/fh?sslmode=verify-full", false)).isNull();
        assertThat(ProductionChecks.databaseTransportProblem("jdbc:postgresql://localhost:5432/fh", false)).isNull();
        assertThat(ProductionChecks.databaseTransportProblem("jdbc:postgresql://10.0.0.5/fh", true)).isNull();
        assertThat(ProductionChecks.databaseTransportProblem("", false)).isNotNull();
    }

    @Test
    void incomplete_configuration_is_listed_without_values() {
        Map<String, String> env = Map.of("freelancehub.auth-code.secret", "short",
                "spring.datasource.url", "jdbc:postgresql://localhost/fh");
        var problems = ProductionChecks.configurationProblems(k -> env.getOrDefault(k, ""));
        assertThat(problems).hasSize(4).noneMatch(p -> p.contains("short"));
    }

    @Test
    void entra_requires_the_web_app_and_the_service_role_and_never_test_keys() {
        Map<String, String> env = new java.util.HashMap<>(Map.of(
                "freelancehub.auth-code.secret", "s".repeat(40),
                "freelancehub.app-url", "https://hub.example.com",
                "freelancehub.mail.smtp-url", "smtps://mailer.example.com:465",
                "freelancehub.auth.entra.tenant-id", "11111111-2222-3333-4444-555555555555",
                "freelancehub.auth.entra.audience", "api://freelance-hub",
                "freelancehub.auth.entra.service-role", "FreelanceHub.Service",
                "spring.datasource.url", "jdbc:postgresql://localhost/fh"));
        assertThat(ProductionChecks.configurationProblems(k -> env.getOrDefault(k, "")))
                .singleElement().asString().contains("web-client-id");
        env.put("freelancehub.auth.entra.web-client-id", "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        assertThat(ProductionChecks.configurationProblems(k -> env.getOrDefault(k, ""))).isEmpty();
        env.put("freelancehub.auth.entra.service-role", "");
        env.put("freelancehub.auth.entra.jwk-set-uri", "http://127.0.0.1:9999/keys");
        assertThat(ProductionChecks.configurationProblems(k -> env.getOrDefault(k, "")))
                .hasSize(2).anyMatch(p -> p.contains("service-role")).anyMatch(p -> p.contains("jwk-set-uri"))
                .noneMatch(p -> p.contains("127.0.0.1"));
    }

    /** Configuration de production complète et valide (aucun problème). */
    private static Map<String, String> validProduction() {
        return new java.util.HashMap<>(Map.of(
                "freelancehub.auth-code.secret", "s".repeat(40),
                "freelancehub.app-url", "https://hub.example.com",
                "freelancehub.mail.smtp-url", "smtps://mailer.example.com:465",
                "freelancehub.auth.entra.tenant-id", "11111111-2222-3333-4444-555555555555",
                "freelancehub.auth.entra.audience", "api://freelance-hub",
                "freelancehub.auth.entra.web-client-id", "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                "freelancehub.auth.entra.service-role", "FreelanceHub.Service",
                "spring.datasource.url", "jdbc:postgresql://localhost/fh"));
    }

    @Test
    void notification_and_reminders_are_never_disabled_in_production() {
        Map<String, String> env = validProduction();
        // Absents : actifs par défaut (E8b, seul expéditeur).
        assertThat(ProductionChecks.configurationProblems(k -> env.getOrDefault(k, ""))).isEmpty();
        env.put("freelancehub.notification.enabled", "TRUE");
        env.put("freelancehub.notification.reminders.enabled", "true");
        assertThat(ProductionChecks.configurationProblems(k -> env.getOrDefault(k, ""))).isEmpty();

        env.put("freelancehub.notification.enabled", "false");
        env.put("freelancehub.notification.reminders.enabled", "false");
        assertThat(ProductionChecks.configurationProblems(k -> env.getOrDefault(k, "")))
                .hasSize(2)
                .anyMatch(p -> p.startsWith("freelancehub.notification.enabled ") && p.contains("seul expéditeur"))
                .anyMatch(p -> p.startsWith("freelancehub.notification.reminders.enabled ") && p.contains("relances"))
                .noneMatch(p -> p.contains("false"));
        // Toute autre valeur que « true » retire aussi les beans (@ConditionalOnBooleanProperty).
        env.put("freelancehub.notification.enabled", "0");
        env.remove("freelancehub.notification.reminders.enabled");
        assertThat(ProductionChecks.configurationProblems(k -> env.getOrDefault(k, "")))
                .singleElement().asString().startsWith("freelancehub.notification.enabled ");
    }

    @Test
    void a_flag_set_without_value_is_not_taken_for_absent() {
        MockEnvironment env = new MockEnvironment();
        validProduction().forEach(env::setProperty);
        // Variable d'environnement posée vide : la condition la lit comme fausse, les e-mails ne partiraient pas.
        env.setProperty("freelancehub.notification.enabled", "");
        assertThatThrownBy(() -> ProductionChecks.verifyConfiguration(env))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("freelancehub.notification.enabled ")
                .hasMessageNotContaining("reminders");
        env.setProperty("freelancehub.notification.enabled", "true");
        env.setProperty("freelancehub.notification.reminders.enabled", " ");
        assertThatThrownBy(() -> ProductionChecks.verifyConfiguration(env))
                .hasMessageContaining("freelancehub.notification.reminders.enabled ");
    }

    /** E8-SEC-01 : base injoignable au démarrage = refus (avant : rôle non vérifié, démarrage poursuivi). */
    @Test
    void unreachable_database_refuses_startup_without_naming_the_database() {
        MockEnvironment env = new MockEnvironment();
        validProduction().forEach(env::setProperty);
        DataSource unreachable = new org.springframework.jdbc.datasource.AbstractDataSource() {
            @Override
            public java.sql.Connection getConnection() throws java.sql.SQLException {
                throw new java.sql.SQLException("Connection to db.internal:5432 refused");
            }

            @Override
            public java.sql.Connection getConnection(String username, String password) throws java.sql.SQLException {
                return getConnection();
            }
        };
        ProductionChecks.verifyConfiguration(env); // configuration valide : seul le rôle reste à vérifier
        assertThatThrownBy(() -> new ProductionChecks.DatabaseRole(unreachable).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("base injoignable au démarrage")
                .hasMessageNotContaining("db.internal");
    }

    @Test
    void transport_rule_names_the_property_never_the_value() {
        assertThat(ProductionChecks.databaseTransportProblem("RETENTION_DATABASE_URL", "jdbc:postgresql://db.example.com/fh", false))
                .startsWith("RETENTION_DATABASE_URL ").doesNotContain("db.example.com");
        assertThat(ProductionChecks.databaseTransportProblem("RETENTION_DATABASE_URL", "postgres://db/fh", false))
                .isEqualTo("RETENTION_DATABASE_URL absente ou illisible");
    }

    @Test
    void privileged_roles_are_refused() {
        assertThat(ProductionChecks.isPrivileged(Map.of("rolsuper", false, "owned", 0, "super_member", false,
                "owner_member", false, "retention_member", false))).isFalse();
        assertThat(ProductionChecks.isPrivileged(Map.of("rolsuper", false, "owned", 3))).isTrue();
        assertThat(ProductionChecks.isPrivileged(Map.of("retention_member", true))).isTrue();
    }
}
