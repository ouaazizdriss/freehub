package com.freelancehub.absence.internal;

import com.freelancehub.shared.Purgeable;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Rétention du module absence (portage de {@code scripts/retention.ts}) : absences supprimées 3 ans après leur fin ;
 * commentaire effacé pour une personne anonymisée.
 */
@Component
class AbsenceRetention implements Purgeable {

    static final int ABSENCE_YEARS = 3;

    @Override
    public String name() {
        return "absence";
    }

    private static LocalDate cutoff(Run run) {
        return Run.day(run.ago(ABSENCE_YEARS, 0));
    }

    @Override
    public List<Line> count(Run run) {
        int n = run.jdbc().sql("SELECT count(*) FROM \"Absence\" WHERE \"endDate\" < :cutoff").param("cutoff", cutoff(run))
                .query(Integer.class).single();
        return List.of(new Line(6, "Absences terminées depuis plus de 3 ans", n));
    }

    @Override
    public void purge(Run run) {
        run.jdbc().sql("DELETE FROM \"Absence\" WHERE \"endDate\" < :cutoff").param("cutoff", cutoff(run)).update();
    }

    @Override
    public void anonymize(Run run, List<Person> persons) {
        if (persons.isEmpty()) return;
        run.jdbc().sql("UPDATE \"Absence\" SET comment = NULL WHERE \"freelancerId\" IN (:ids)")
                .param("ids", persons.stream().map(Person::freelancerId).toList()).update();
    }
}
