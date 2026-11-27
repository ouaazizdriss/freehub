package com.freelancehub.timesheet.internal;

import com.freelancehub.shared.Purgeable;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Rétention du module timesheet (portage de {@code scripts/retention.ts}). CRA, jours et totaux sont des pièces
 * comptables (Code de commerce L123-22) : conservés 10 ans à compter de la clôture de l'exercice. Les CRA soumis et
 * validés sont verrouillés par les triggers : seule la transaction de la purge, en fh_retention avec
 * {@code app.retention_purge}, peut les supprimer, ou effacer les commentaires d'une personne anonymisée (ils ne font
 * pas partie du contenu scellé : la vérification des documents n'en dépend pas).
 */
@Component
class TimesheetRetention implements Purgeable {

    static final int TIMESHEET_YEARS = 10;

    @Override
    public String name() {
        return "timesheet";
    }

    private static LocalDate cutoff(Run run) {
        return Run.day(run.fiscalCutoff(TIMESHEET_YEARS));
    }

    @Override
    public List<Line> count(Run run) {
        int n = run.jdbc().sql("SELECT count(*) FROM \"Timesheet\" WHERE month < :cutoff").param("cutoff", cutoff(run))
                .query(Integer.class).single();
        return List.of(new Line(1, "CRA de plus de 10 ans", n));
    }

    @Override
    public void purge(Run run) {
        LocalDate cutoff = cutoff(run);
        run.jdbc().sql("""
                DELETE FROM "TimesheetDay" WHERE "timesheetId" IN (SELECT id FROM "Timesheet" WHERE month < :cutoff)
                """).param("cutoff", cutoff).update();
        run.jdbc().sql("DELETE FROM \"Timesheet\" WHERE month < :cutoff").param("cutoff", cutoff).update();
    }

    @Override
    public void anonymize(Run run, List<Person> persons) {
        if (persons.isEmpty()) return;
        run.jdbc().sql("""
                UPDATE "TimesheetDay" SET comment = NULL
                 WHERE "timesheetId" IN (SELECT id FROM "Timesheet" WHERE "freelancerId" IN (:ids))
                """).param("ids", persons.stream().map(Person::freelancerId).toList()).update();
    }

    /** Signatures figées sur les CRA conservés. */
    @Override
    public Set<String> referencedFiles(Run run) {
        return new HashSet<>(run.jdbc().sql("SELECT \"signatureKey\" FROM \"Timesheet\" WHERE \"signatureKey\" IS NOT NULL")
                .query(String.class).list());
    }
}
