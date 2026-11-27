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
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Contrôles au démarrage en production (portage de {@code src/instrumentation.ts}) : une configuration
 * dangereuse ou incomplète empêche le démarrage. Les valeurs ne sont jamais journalisées (invariant 10).
 * <p>
 * E8-SEC-01 : ils s'exécutent pendant la création du contexte, donc avant que le serveur web n'ouvre son port (Tomcat
 * ne démarre qu'à la fin du rafraîchissement du contexte) : une configuration refusée n'a jamais servi de requête.
 * <ul>
 *   <li>configuration ({@link #configurationProblems}) : post-traitement de la fabrique de beans, avant la création de
 *       tout bean, donc avant toute connexion à la base (aucun identifiant envoyé vers une base distante sans TLS) ;</li>
 *   <li>rôle de connexion ({@link DatabaseRole}) : à la création de son bean ; base injoignable = refus.</li>
 * </ul>
 * Les tâches ponctuelles (profils migrate et retention) se lancent sans le profil prod : rôle propriétaire ou
 * fh_retention, e-mails coupés, tous refusés ici ; leur transport vers la base est contrôlé par {@link TaskDatabaseChecks}.
 */
@Component
@Profile("prod")
class ProductionChecks implements BeanFactoryPostProcessor, EnvironmentAware {

    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    private static final Set<String> TLS_MODES = Set.of("require", "verify-ca", "verify-full");
    /** Drapeaux booléens actifs par défaut (absents = vrai) : seul expéditeur des e-mails et des relances (E8b). */
    static final Set<String> SENDER_FLAGS = Set.of("freelancehub.notification.enabled",
            "freelancehub.notification.reminders.enabled");

    private Environment env;

    @Override
    public void setEnvironment(Environment env) {
        this.env = env;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        verifyConfiguration(env);
    }

    static void verifyConfiguration(Environment env) {
        List<String> problems = configurationProblems(name -> value(env, name));
        if (!problems.isEmpty())
            throw new IllegalStateException("Configuration de production invalide :\n- " + String.join("\n- ", problems));
    }

    /**
     * Valeur rognée, vide si la propriété est absente. Drapeau de {@link #SENDER_FLAGS} : valeur brute, comme la lit
     * sa condition ; posé sans valeur (variable d'environnement vide), il est désactivé et ne passe pas pour absent.
     */
    private static String value(Environment env, String name) {
        String value = env.getProperty(name);
        if (value == null) return "";
        if (!SENDER_FLAGS.contains(name)) return value.trim();
        return value.isEmpty() ? "(vide)" : value;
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
        // E8b : Spring est le seul expéditeur. Absent : actif (défaut) ; toute autre valeur que « true » retire les
        // écouteurs ou les relances (@ConditionalOnBooleanProperty).
        if (disabled(env.apply("freelancehub.notification.enabled")))
            problems.add("freelancehub.notification.enabled (NOTIFICATION_ENABLED) doit rester actif en production : "
                    + "Spring est le seul expéditeur des e-mails");
        if (disabled(env.apply("freelancehub.notification.reminders.enabled")))
            problems.add("freelancehub.notification.reminders.enabled (NOTIFICATION_REMINDERS_ENABLED) doit rester actif "
                    + "en production : Spring est le seul à envoyer les relances");
        if (!env.apply("freelancehub.auth.dev-token-secret").isEmpty())
            problems.add("freelancehub.auth.dev-token-secret est interdit en production (jetons locaux réservés au développement)");
        if (env.apply("freelancehub.auth.entra.tenant-id").isEmpty() || env.apply("freelancehub.auth.entra.audience").isEmpty())
            problems.add("freelancehub.auth.entra.tenant-id et .audience sont obligatoires (ADR-0025)");
        if (!env.apply("freelancehub.auth.entra.tenant-id").isEmpty()) {
            // ADR-0030 : seule application appelante admise (API, connexion, canal service) et audience des jetons
            // d'identité ; sans elle, tout jeton Entra est refusé.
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

    /** Drapeau actif par défaut : vide = absent ; toute autre valeur que « true » (casse indifférente) le désactive. */
    private static boolean disabled(String flag) {
        return !flag.isEmpty() && !"true".equalsIgnoreCase(flag);
    }

    /** Base distante : TLS obligatoire (SEC-11), sauf hôte local ou réseau privé déclaré de confiance. */
    static String databaseTransportProblem(String jdbcUrl, boolean allowPlaintext) {
        return databaseTransportProblem("spring.datasource.url", jdbcUrl, allowPlaintext);
    }

    /**
     * Même règle pour toute URL JDBC ({@code property} : nom cité dans le message, jamais la valeur) ; aussi appliquée
     * aux tâches migrate et retention ({@link TaskDatabaseChecks}, E8-SEC-06). Échappatoire :
     * {@code freelancehub.database.allow-plaintext} ({@code FREELANCEHUB_DATABASE_ALLOW_PLAINTEXT=true}).
     */
    static String databaseTransportProblem(String property, String jdbcUrl, boolean allowPlaintext) {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) return property + " absente ou illisible";
        URI uri;
        try {
            uri = URI.create(jdbcUrl.substring("jdbc:".length()));
        } catch (IllegalArgumentException e) {
            return property + " absente ou illisible";
        }
        if (allowPlaintext || (uri.getHost() != null && LOCAL_HOSTS.contains(uri.getHost()))) return null;
        String mode = queryParam(uri.getRawQuery(), "sslmode");
        return mode != null && TLS_MODES.contains(mode) ? null
                : property + " vers un hôte distant sans sslmode=verify-full (ou require) : connexion non chiffrée";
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
     * d'eux ou de fh_retention : chacun pourrait lever les verrous des CRA (SEC-02, backend/db/roles.sql).
     * Vérifié à la création de ce bean, avant le démarrage du serveur web. Base injoignable ou requête en échec :
     * démarrage refusé (E8-SEC-01, « fail closed ») ; le message ne cite que le type de l'erreur, jamais l'adresse ni les
     * identifiants de la base (invariant 10).
     */
    @Component
    @Profile("prod")
    static class DatabaseRole implements InitializingBean {

        private final DataSource dataSource;

        DatabaseRole(DataSource dataSource) {
            this.dataSource = dataSource;
        }

        @Override
        public void afterPropertiesSet() {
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
                throw new IllegalStateException("Configuration de production invalide :\n- base injoignable au démarrage : rôle "
                        + "de connexion non vérifié, démarrage refusé (" + e.getClass().getSimpleName() + ")");
            }
            if (isPrivileged(row))
                throw new IllegalStateException("Configuration de production invalide :\n- le rôle de connexion est "
                        + "superutilisateur ou propriétaire des tables : utiliser le rôle fh_app (backend/db/roles.sql)");
        }
    }

    static boolean isPrivileged(Map<String, Object> row) {
        return Boolean.TRUE.equals(row.get("rolsuper"))
                || ((Number) row.getOrDefault("owned", 0)).intValue() > 0
                || Boolean.TRUE.equals(row.get("super_member"))
                || Boolean.TRUE.equals(row.get("owner_member"))
                || Boolean.TRUE.equals(row.get("retention_member"));
    }
}
