package com.freelancehub.platform.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * E8-SEC-06 — Tâches d'exploitation (profils {@code migrate} et {@code retention}, ADR-0031) : même exigence de TLS vers
 * une base distante que l'application en production ({@link ProductionChecks#databaseTransportProblem}), puisque ces
 * tâches remplacent le profil {@code prod} et transmettent les identifiants du propriétaire du schéma ou de
 * {@code fh_retention}. Hôte local admis ; réseau privé de confiance : {@code FREELANCEHUB_DATABASE_ALLOW_PLAINTEXT=true}.
 * <ul>
 *   <li>migrate : {@code spring.datasource.url} ({@code DATABASE_URL}, connexion de Flyway) ;</li>
 *   <li>retention : {@code spring.datasource.url} et, s'il est renseigné, {@code freelancehub.retention.datasource.url}
 *       ({@code RETENTION_DATABASE_URL}, connexion de la purge).</li>
 * </ul>
 * Post-traitement de la fabrique de beans : le contrôle s'exécute avant la création de tout bean, donc avant que
 * Flyway ou un pool de connexions n'ouvre la moindre connexion. Les valeurs ne sont jamais citées (invariant 10).
 */
@Component
@Profile("migrate | retention")
class TaskDatabaseChecks implements BeanFactoryPostProcessor, EnvironmentAware {

    private Environment env;

    @Override
    public void setEnvironment(Environment env) {
        this.env = env;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        List<String> problems = problems(env.matchesProfiles("retention"), name -> {
            String value = env.getProperty(name);
            return value == null ? "" : value.trim();
        });
        if (!problems.isEmpty())
            throw new IllegalStateException("Configuration de la tâche invalide :\n- " + String.join("\n- ", problems));
    }

    static List<String> problems(boolean retention, Function<String, String> env) {
        boolean allowPlaintext = "true".equals(env.apply("freelancehub.database.allow-plaintext"));
        List<String> problems = new ArrayList<>();
        String application = ProductionChecks.databaseTransportProblem("spring.datasource.url (DATABASE_URL)",
                env.apply("spring.datasource.url"), allowPlaintext);
        if (application != null) problems.add(application);
        String purgeUrl = env.apply("freelancehub.retention.datasource.url");
        if (retention && !purgeUrl.isEmpty()) {
            String purge = ProductionChecks.databaseTransportProblem(
                    "freelancehub.retention.datasource.url (RETENTION_DATABASE_URL)", purgeUrl, allowPlaintext);
            if (purge != null) problems.add(purge);
        }
        return problems;
    }
}
