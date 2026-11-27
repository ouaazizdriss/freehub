package com.freelancehub.platform.internal;

import com.freelancehub.shared.Secrets;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Contrôles au démarrage en production (portage de {@code src/instrumentation.ts}) : une configuration
 * dangereuse ou incomplète empêche le démarrage. Les valeurs ne sont jamais journalisées (invariant 10).
 */
@Component
@Profile("prod")
class ProductionChecks implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ProductionChecks.class);
    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    private static final Set<String> TLS_MODES = Set.of("require", "verify-ca", "verify-full");

    private final Environment env;
    private final DataSource dataSource;

    ProductionChecks(Environment env, DataSource dataSource) {
        this.env = env;
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<String> problems = configurationProblems(name -> env.getProperty(name, "").trim());
        if (!problems.isEmpty())
            throw new IllegalStateException("Configuration de production invalide :\n- " + String.join("\n- ", problems));
        verifyDatabaseRole();
    }

    static List<String> configurationProblems(Function<String, String> env) {
        List<String> problems = new ArrayList<>();
        String codeSecret = env.apply("freelancehub.auth-code.secret");
        if (codeSecret.length() < Secrets.MIN_LENGTH)
            problems.add("freelancehub.auth-code.secret absent ou trop court (32 caractères minimum)");
        if (!env.apply("freelancehub.app-url").startsWith("https://"))
            problems.add("freelancehub.app-url doit être l'URL HTTPS publique de l'application");
        // Même variable que Next.js (SMTP_URL) ; le détail de l'URL est vérifié par le module notification au démarrage.
        String smtp = env.apply("freelancehub.mail.smtp-url").toLowerCase(Locale.ROOT);
        if (!smtp.startsWith("smtp://") && !smtp.startsWith("smtps://"))
            problems.add("freelancehub.mail.smtp-url (SMTP_URL) absent ou illisible : les notifications ne partiraient pas");
        if ("false".equalsIgnoreCase(env.apply("freelancehub.mail.enabled")))
            problems.add("freelancehub.mail.enabled=false est interdit en production (e-mails seulement journalisés)");
        if (!env.apply("freelancehub.auth.dev-token-secret").isEmpty())
            problems.add("freelancehub.auth.dev-token-secret est interdit en production (jetons locaux réservés au développement)");
        if (env.apply("freelancehub.auth.entra.tenant-id").isEmpty() || env.apply("freelancehub.auth.entra.audience").isEmpty())
            problems.add("freelancehub.auth.entra.tenant-id et .audience sont obligatoires (ADR-0025)");
        if (!env.apply("freelancehub.auth.entra.tenant-id").isEmpty()) {
            // ADR-0030 : audience des jetons d'identité de la connexion et seul appelant admis sur le canal service.
            if (env.apply("freelancehub.auth.entra.web-client-id").isEmpty())
                problems.add("freelancehub.auth.entra.web-client-id (application web Next.js) est obligatoire avec Entra (ADR-0030)");
            if (env.apply("freelancehub.auth.entra.service-role").isEmpty())
                problems.add("freelancehub.auth.entra.service-role (rôle d'application du jeton de service) ne doit pas être vide (ADR-0030)");
        }
        if (!env.apply("freelancehub.auth.entra.jwk-set-uri").isEmpty())
            problems.add("freelancehub.auth.entra.jwk-set-uri est réservé aux tests : en production, seules les clés publiées du tenant");
        String dbProblem = databaseTransportProblem(env.apply("spring.datasource.url"),
                "true".equals(env.apply("freelancehub.database.allow-plaintext")));
        if (dbProblem != null) problems.add(dbProblem);
        return problems;
    }

    /** Base distante : TLS obligatoire (SEC-11), sauf hôte local ou réseau privé déclaré de confiance. */
    static String databaseTransportProblem(String jdbcUrl, boolean allowPlaintext) {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) return "spring.datasource.url absente ou illisible";
        URI uri;
        try {
            uri = URI.create(jdbcUrl.substring("jdbc:".length()));
        } catch (IllegalArgumentException e) {
            return "spring.datasource.url absente ou illisible";
        }
        if (allowPlaintext || (uri.getHost() != null && LOCAL_HOSTS.contains(uri.getHost()))) return null;
        String mode = queryParam(uri.getRawQuery(), "sslmode");
        return mode != null && TLS_MODES.contains(mode) ? null
                : "spring.datasource.url vers un hôte distant sans sslmode=verify-full (ou require) : connexion non chiffrée";
    }

    private static String queryParam(String query, String name) {
        if (query == null) return null;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) return pair.substring(eq + 1);
        }
        return null;
    }

    /**
     * Le rôle de connexion ne doit être ni superutilisateur, ni propriétaire des tables, ni membre de l'un
     * d'eux ou de fh_retention : chacun pourrait lever les verrous des CRA (SEC-02, prisma/roles.sql).
     */
    void verifyDatabaseRole() {
        Map<String, Object> row;
        try {
            row = JdbcClient.create(dataSource).sql("""
                    SELECT r.rolsuper,
                           (SELECT count(*)::int FROM pg_catalog.pg_tables
                             WHERE schemaname = current_schema() AND tableowner = current_user) AS owned,
                           EXISTS (SELECT 1 FROM pg_catalog.pg_roles s
                                    WHERE s.rolsuper AND pg_catalog.pg_has_role(current_user, s.oid, 'MEMBER')) AS super_member,
                           coalesce((SELECT pg_catalog.pg_has_role(current_user, t.tableowner, 'MEMBER') FROM pg_catalog.pg_tables t
                                      WHERE t.schemaname = current_schema() AND t.tablename = 'Timesheet'), false) AS owner_member,
                           (EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'fh_retention')
                              AND pg_catalog.pg_has_role(current_user, 'fh_retention', 'MEMBER')) AS retention_member
                      FROM pg_catalog.pg_roles r WHERE r.rolname = current_user
                    """).query().singleRow();
        } catch (RuntimeException e) {
            log.warn("[config] Rôle de la base non vérifié : base injoignable au démarrage.");
            return;
        }
        if (isPrivileged(row))
            throw new IllegalStateException("Configuration de production invalide :\n- le rôle de connexion est superutilisateur "
                    + "ou propriétaire des tables : utiliser le rôle fh_app (prisma/roles.sql)");
    }

    static boolean isPrivileged(Map<String, Object> row) {
        return Boolean.TRUE.equals(row.get("rolsuper"))
                || ((Number) row.getOrDefault("owned", 0)).intValue() > 0
                || Boolean.TRUE.equals(row.get("super_member"))
                || Boolean.TRUE.equals(row.get("owner_member"))
                || Boolean.TRUE.equals(row.get("retention_member"));
    }
}
