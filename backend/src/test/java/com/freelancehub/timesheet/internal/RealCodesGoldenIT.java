package com.freelancehub.timesheet.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Golden test sur codes réels (plan 2.6, critère E4) : sur une copie de base, chaque CRA soumis ou validé scellé
 * par Next.js est rechargé et son code recalculé en Java ; 100 % doivent être retrouvés.
 * <p>
 * Connexion en LECTURE SEULE (aucune écriture possible). Désactivé sauf si GOLDEN_DB_URL est défini :
 * <pre>
 * GOLDEN_DB_URL=postgresql://user:pass@localhost:5433/freelancehub_demo GOLDEN_SECRET=… \
 *   mvn test -Dtest=RealCodesGoldenIT
 * </pre>
 * GOLDEN_SECRET : secret du code d'authenticité de l'environnement d'origine (AUTH_CODE_SECRET, ou AUTH_SECRET en
 * développement) ; GOLDEN_PREVIOUS facultatif. Jamais affiché.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfEnvironmentVariable(named = "GOLDEN_DB_URL", matches = ".+")
class RealCodesGoldenIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        URI u = URI.create(System.getenv("GOLDEN_DB_URL"));
        String[] cred = u.getUserInfo().split(":", 2);
        r.add("spring.datasource.url", () -> "jdbc:postgresql://" + u.getHost() + ":" + u.getPort() + u.getPath());
        r.add("spring.datasource.username", () -> java.net.URLDecoder.decode(cred[0], java.nio.charset.StandardCharsets.UTF_8));
        r.add("spring.datasource.password", () -> java.net.URLDecoder.decode(cred[1], java.nio.charset.StandardCharsets.UTF_8));
        r.add("spring.datasource.hikari.read-only", () -> "true");
        r.add("spring.flyway.enabled", () -> "false");
        r.add("spring.modulith.events.republish-outstanding-events-on-restart", () -> "false");
        r.add("freelancehub.auth-code.secret", () -> System.getenv("GOLDEN_SECRET"));
        r.add("freelancehub.auth-code.previous", () -> System.getenv().getOrDefault("GOLDEN_PREVIOUS", ""));
    }

    @Autowired Sealer sealer;
    @Autowired JdbcClient jdbc;

    @Test
    void every_stored_code_is_recomputed_identically_in_java() {
        List<String> ids = jdbc.sql("""
                SELECT id FROM "Timesheet" WHERE status IN ('SUBMITTED', 'VALIDATED') AND "authCode" IS NOT NULL ORDER BY id
                """).query(String.class).list();
        long matched = ids.stream().filter(id -> sealer.storedCodeMatches(id).orElse(false)).count();
        List<String> mismatched = ids.stream().filter(id -> !sealer.storedCodeMatches(id).orElse(false)).toList();
        System.out.println("[golden] codes réels retrouvés : " + matched + "/" + ids.size() + (mismatched.isEmpty() ? "" : " — écarts : " + mismatched));
        assertThat(ids).isNotEmpty();
        assertThat(mismatched).isEmpty();
    }
}
