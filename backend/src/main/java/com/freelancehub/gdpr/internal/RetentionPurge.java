package com.freelancehub.gdpr.internal;

import com.freelancehub.gdpr.internal.RetentionConfiguration.RetentionDatabase;
import com.freelancehub.platform.FileStorage;
import com.freelancehub.shared.Purgeable;
import com.freelancehub.shared.Purgeable.Line;
import com.freelancehub.shared.Purgeable.Person;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Purge de rétention RGPD (ADR-0023), portage de {@code scripts/retention.ts} : simulation par défaut (comptes
 * seulement), application sur demande explicite. Les {@code Purgeable} des modules s'exécutent sur la connexion de la
 * purge (rôle {@code fh_retention}) ; en application, dans une seule transaction où {@code app.retention_purge} est
 * activé par {@code set_config(…, true)} : le réglage disparaît avec la transaction, les CRA figés restent verrouillés
 * pour toute autre transaction. Les fichiers sont supprimés après validation, clés de stockage contrôlées.
 */
class RetentionPurge {

    private static final Logger log = LoggerFactory.getLogger(RetentionPurge.class);

    /** Rapport : lignes dans l'ordre de {@code retention.ts}, fichiers supprimés après validation (application). */
    record Report(boolean applied, List<Line> lines, int filesRemoved, int filesFailed) {}

    private final RetentionDatabase database;
    private final List<Purgeable> purgeables;
    private final FileStorage storage;
    private final int fiscalYearEndMonth;

    RetentionPurge(RetentionDatabase database, List<Purgeable> purgeables, FileStorage storage, int fiscalYearEndMonth) {
        if (fiscalYearEndMonth < 1 || fiscalYearEndMonth > 12)
            throw new IllegalStateException("FISCAL_YEAR_END_MONTH : mois de clôture de l'exercice attendu (1 à 12)");
        this.database = database;
        // Ordre stable ; aucune dépendance d'ordre entre modules (toutes les suppressions précèdent les anonymisations).
        this.purgeables = purgeables.stream().sorted(Comparator.comparing(Purgeable::name)).toList();
        this.storage = storage;
        this.fiscalYearEndMonth = fiscalYearEndMonth;
    }

    Report run(boolean apply) {
        return run(apply, Instant.now());
    }

    /** {@code now} : instant de référence (tests de bornes). */
    Report run(boolean apply, Instant now) {
        Execution run = new Execution(now.truncatedTo(ChronoUnit.MILLIS), apply);
        verifyRole();
        List<Line> lines = purgeables.stream().flatMap(p -> p.count(run).stream())
                .sorted(Comparator.comparingInt(Line::rank)).toList();
        if (!apply) {
            log.info("[retention] Simulation : {}", summary(lines));
            return new Report(false, lines, 0, 0);
        }
        database.transactions().executeWithoutResult(status -> {
            JdbcClient jdbc = database.jdbc();
            jdbc.sql("SELECT set_config('app.retention_purge', 'on', true)").query(String.class).single();
            // La base décide : sans fh_retention (ou superutilisateur), les verrous ne seraient pas levés.
            if (!Boolean.TRUE.equals(jdbc.sql("SELECT fh_retention_purge()").query(Boolean.class).single()))
                throw new IllegalStateException("Purge refusée : le rôle de connexion ne lève pas les verrous des CRA (fh_retention).");
            for (Purgeable p : purgeables) p.purge(run);
            // Conditions relues dans la transaction : un compte réactivé entre-temps n'est pas anonymisé.
            List<Person> persons = purgeables.stream().flatMap(p -> p.dormant(run).stream()).distinct().toList();
            for (Purgeable p : purgeables) p.anonymize(run, persons);
        });
        // Après validation ; un échec est rattrapé au prochain passage (fichier orphelin).
        int removed = 0, failed = 0;
        for (String key : run.files) {
            if (!FileStorage.isKey(key)) continue;
            try {
                storage.remove(key);
                removed++;
            } catch (RuntimeException e) {
                failed++;
                log.warn("[retention] Fichier non supprimé ({}) : {}", key, e.getClass().getSimpleName());
            }
        }
        log.info("[retention] Purge appliquée : {} ; fichiers supprimés : {}, en échec : {}", summary(lines), removed, failed);
        return new Report(true, lines, removed, failed);
    }

    /**
     * Rôle de la connexion : membre de {@code fh_retention} (backend/db/roles.sql), jamais un superutilisateur. Vérifié avant
     * toute lecture, en simulation comme en application.
     */
    private void verifyRole() {
        Map<String, Object> row = database.jdbc().sql("""
                SELECT r.rolsuper AS super,
                       (EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'fh_retention')
                          AND pg_catalog.pg_has_role(current_user, 'fh_retention', 'MEMBER')) AS retention
                  FROM pg_catalog.pg_roles r WHERE r.rolname = current_user
                """).query().singleRow();
        if (Boolean.TRUE.equals(row.get("super")) || !Boolean.TRUE.equals(row.get("retention")))
            throw new IllegalStateException("Purge refusée : se connecter avec le rôle fh_retention (backend/db/roles.sql), "
                    + "ni superutilisateur ni rôle de l'application.");
    }

    /**
     * {@code ago()} de retention.ts : {@code setUTCFullYear(année - years, mois - months)}, heure conservée, jour du mois
     * reporté sur le mois suivant s'il n'existe pas (31 mars - 1 mois = 3 mars), comme {@code Date}.
     */
    static LocalDateTime ago(Instant now, int years, int months) {
        LocalDateTime t = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        long index = (long) (t.getYear() - years) * 12 + (t.getMonthValue() - 1 - months);
        return LocalDateTime.of((int) Math.floorDiv(index, 12), (int) Math.floorMod(index, 12) + 1, 1, t.getHour(),
                t.getMinute(), t.getSecond(), t.getNano()).plusDays(t.getDayOfMonth() - 1);
    }

    /**
     * {@code fiscalCutoff()} de retention.ts : premier jour suivant la clôture du dernier exercice clos depuis au moins
     * {@code years} ans (le 24/11/2026, exercice calendaire, 10 ans : le 1er janvier 2016).
     */
    static LocalDateTime fiscalCutoff(Instant now, int fiscalYearEndMonth, int years) {
        LocalDateTime t = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        int lastClosedEndYear = t.getMonthValue() > fiscalYearEndMonth ? t.getYear() - years : t.getYear() - years - 1;
        return LocalDate.of(lastClosedEndYear, 1, 1).plusMonths(fiscalYearEndMonth).atStartOfDay();
    }

    private static String summary(List<Line> lines) {
        return String.join(", ", lines.stream().map(l -> l.label() + " = " + l.count()).toList());
    }

    /** Exécution en cours, passée aux modules. */
    private final class Execution implements Purgeable.Run {

        private final Instant now;
        private final boolean apply;
        private final Set<String> files = new LinkedHashSet<>();

        Execution(Instant now, boolean apply) {
            this.now = now;
            this.apply = apply;
        }

        @Override
        public Instant now() {
            return now;
        }

        @Override
        public boolean apply() {
            return apply;
        }

        @Override
        public JdbcClient jdbc() {
            return database.jdbc();
        }

        @Override
        public LocalDateTime ago(int years, int months) {
            return RetentionPurge.ago(now, years, months);
        }

        @Override
        public LocalDateTime fiscalCutoff(int years) {
            return RetentionPurge.fiscalCutoff(now, fiscalYearEndMonth, years);
        }

        @Override
        public Set<String> referencedFiles() {
            Set<String> keys = new HashSet<>();
            for (Purgeable p : purgeables) keys.addAll(p.referencedFiles(this));
            return keys;
        }

        @Override
        public void deleteFileAfterCommit(String key) {
            if (key != null) files.add(key);
        }
    }
}
