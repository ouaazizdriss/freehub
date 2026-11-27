package com.freelancehub;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.modulith.Modulithic;

/**
 * Freelance Hub : monolithe modulaire (D1). Chaque sous-paquet direct est un module applicatif dont les
 * dépendances autorisées sont déclarées dans son {@code package-info.java} et vérifiées par
 * {@code ModularityTests}.
 */
@Modulithic(systemName = "Freelance Hub", sharedModules = "shared")
@SpringBootApplication
public class FreelanceHubApplication {

    public static void main(String[] args) {
        // Les colonnes timestamp(3) du schéma Prisma sont en UTC sans fuseau : JVM et sessions PostgreSQL en UTC,
        // sinon now(), CURRENT_TIMESTAMP et les conversions JDBC décaleraient les instants par rapport à Next.js.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        ConfigurableApplicationContext context = SpringApplication.run(FreelanceHubApplication.class, args);
        // Commande d'exploitation (profil retention) : la purge s'est exécutée au démarrage ; le processus s'arrête.
        if (context.getEnvironment().matchesProfiles("retention")) System.exit(SpringApplication.exit(context));
    }
}
