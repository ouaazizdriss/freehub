package com.freelancehub.platform.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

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

    @Test
    void privileged_roles_are_refused() {
        assertThat(ProductionChecks.isPrivileged(Map.of("rolsuper", false, "owned", 0, "super_member", false,
                "owner_member", false, "retention_member", false))).isFalse();
        assertThat(ProductionChecks.isPrivileged(Map.of("rolsuper", false, "owned", 3))).isTrue();
        assertThat(ProductionChecks.isPrivileged(Map.of("retention_member", true))).isTrue();
    }
}
