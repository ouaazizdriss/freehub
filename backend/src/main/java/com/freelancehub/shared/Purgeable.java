package com.freelancehub.shared;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Contrat de rétention RGPD (D14, ADR-0023) : chaque module qui détient des données personnelles l'implémente, porte
 * ses durées et ne lit ou n'écrit que ses propres tables, par la connexion de la purge ({@link Run#jdbc()}). Le module
 * gdpr exécute toutes les implémentations, comme {@code scripts/retention.ts} :
 * <ol>
 *   <li>{@link #count} hors transaction : lignes du rapport (simulation, et avant toute application) ;</li>
 *   <li>en mode application seulement, une transaction unique connectée en {@code fh_retention}, avec
 *       {@code app.retention_purge} activé localement à la transaction (seule exception aux verrous des CRA) :
 *       {@link #purge} de chaque module, puis {@link #anonymize} des personnes désignées par {@link #dormant}, relues
 *       dans la transaction ;</li>
 *   <li>après validation de la transaction : suppression des fichiers demandés par {@link Run#deleteFileAfterCommit},
 *       clés de stockage valides seulement.</li>
 * </ol>
 */
public interface Purgeable {

    /** Nom stable de la purge (journal) : celui du module. */
    String name();

    /**
     * Lignes du rapport : ce qui est échu, sans rien modifier. Peut demander la suppression de fichiers après
     * validation ({@link Run#deleteFileAfterCommit}) : elle n'a lieu qu'en mode application, si la transaction réussit.
     */
    List<Line> count(Run run);

    /** Supprime les données échues du module (transaction de la purge, mode application). */
    default void purge(Run run) {}

    /** Personnes (fiche freelance et compte) que la règle portée par ce module désigne pour l'anonymisation. */
    default List<Person> dormant(Run run) {
        return List.of();
    }

    /** Anonymise les données du module pour ces personnes (transaction de la purge, mode application). */
    default void anonymize(Run run, List<Person> persons) {}

    /** Clés de stockage encore référencées par les tables du module (fichiers orphelins, signatures figées). */
    default Set<String> referencedFiles(Run run) {
        return Set.of();
    }

    /** Ligne du rapport ; {@code rank} : position dans le tableau (celle de {@code retention.ts}). */
    record Line(int rank, String label, int count) {}

    record Person(String freelancerId, String userId) {}

    /** Exécution en cours, fournie par le module gdpr. */
    interface Run {

        /** Instant de référence de l'exécution (UTC, à la milliseconde). */
        Instant now();

        boolean apply();

        /** Connexion de la purge (rôle fh_retention) ; dans la transaction de la purge pendant l'application. */
        JdbcClient jdbc();

        /** {@code now} moins des années et des mois, en heure UTC (arithmétique de {@code Date} : jour reporté). */
        LocalDateTime ago(int years, int months);

        /** Premier instant encore conservé : exercices clos depuis plus de {@code years} ans purgeables. */
        LocalDateTime fiscalCutoff(int years);

        /** Clés référencées par les tables de tous les modules, dans l'état courant de la connexion de la purge. */
        Set<String> referencedFiles();

        /** Fichier à supprimer après validation de la purge (ignoré en simulation, et si la clé est hors format). */
        void deleteFileAfterCommit(String key);

        /** Date calendaire d'un seuil, comme PostgreSQL lit un instant comparé à une colonne {@code date}. */
        static LocalDate day(LocalDateTime cutoff) {
            return cutoff.toLocalDate();
        }
    }
}
