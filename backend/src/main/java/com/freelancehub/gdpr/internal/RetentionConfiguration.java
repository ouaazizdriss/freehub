package com.freelancehub.gdpr.internal;

import com.freelancehub.platform.FileStorage;
import com.freelancehub.shared.Purgeable;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Purge RGPD (E7) : active seulement si {@code freelancehub.retention.enabled} (profil {@code retention}, tests). Elle
 * se connecte avec ses propres identifiants ({@code RETENTION_DATABASE_USER} / {@code _PASSWORD}, rôle
 * {@code fh_retention}), jamais avec ceux de l'application : le serveur web ne détient pas ces identifiants. Pool
 * privé d'une connexion, non exposé comme {@code DataSource} (la source de l'application reste la seule source et le
 * seul gestionnaire de transactions de Spring), sessions en UTC comme l'application.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("freelancehub.retention.enabled")
class RetentionConfiguration {

    /** Connexion de la purge : un seul client JDBC et ses transactions. */
    record RetentionDatabase(JdbcClient jdbc, TransactionTemplate transactions, HikariDataSource pool) implements AutoCloseable {
        @Override
        public void close() {
            pool.close();
        }
    }

    @Bean
    RetentionDatabase retentionDatabase(@Value("${freelancehub.retention.datasource.url:}") String url,
                                        @Value("${freelancehub.retention.datasource.username:}") String username,
                                        @Value("${freelancehub.retention.datasource.password:}") String password,
                                        ObjectProvider<JdbcConnectionDetails> application) {
        if (username.isBlank())
            throw new IllegalStateException("Purge RGPD : RETENTION_DATABASE_USER (rôle fh_retention) et "
                    + "RETENTION_DATABASE_PASSWORD sont obligatoires ; les identifiants de l'application ne sont jamais utilisés.");
        String jdbcUrl = url.isBlank() ? application.getObject().getJdbcUrl() : url;
        HikariConfig config = new HikariConfig();
        config.setPoolName("retention");
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(1);
        config.setMinimumIdle(0);
        // Pas de connexion au démarrage : seulement quand la purge s'exécute.
        config.setInitializationFailTimeout(-1);
        // Colonnes timestamp(3) en UTC sans fuseau, comme la connexion de l'application (ADR-0028).
        config.setConnectionInitSql("SET TIME ZONE 'UTC'");
        HikariDataSource pool = new HikariDataSource(config);
        return new RetentionDatabase(JdbcClient.create(pool), new TransactionTemplate(new DataSourceTransactionManager(pool)), pool);
    }

    @Bean
    RetentionPurge retentionPurge(RetentionDatabase database, List<Purgeable> purgeables, FileStorage storage,
                                  @Value("${freelancehub.retention.fiscal-year-end-month:12}") int fiscalYearEndMonth) {
        return new RetentionPurge(database, purgeables, storage, fiscalYearEndMonth);
    }
}
