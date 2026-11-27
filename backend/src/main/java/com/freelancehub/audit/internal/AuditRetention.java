package com.freelancehub.audit.internal;

import com.freelancehub.shared.Purgeable;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Rétention du journal d'audit (portage de {@code scripts/retention.ts}) : transitions conservées 10 ans avec les CRA
 * (exercices clos), traces de téléchargement 1 an, événements de sécurité 12 mois (recommandation CNIL, à confirmer par
 * le DPO) ; détails des actions sur la fiche d'une personne anonymisée effacés.
 */
@Component
class AuditRetention implements Purgeable {

    static final int AUDIT_YEARS = 10;
    static final int DOWNLOAD_LOG_MONTHS = 12;
    static final int SECURITY_LOG_MONTHS = 12;
    static final List<String> DOWNLOADS = List.of("PDF_DOWNLOAD", "XLSX_DOWNLOAD", "MONTHLY_XLSX");

    @Override
    public String name() {
        return "audit";
    }

    /** {@code where} : fragment constant ; seules les valeurs passent en paramètres. */
    private static int count(Run run, String where, LocalDateTime cutoff) {
        JdbcClient.StatementSpec spec = run.jdbc().sql("SELECT count(*) FROM \"AuditLog\" WHERE " + where).param("cutoff", cutoff);
        if (where.contains(":downloads")) spec = spec.param("downloads", DOWNLOADS);
        return spec.query(Integer.class).single();
    }

    @Override
    public List<Line> count(Run run) {
        return List.of(
                new Line(2, "Journal d'audit de plus de 10 ans",
                        count(run, "\"createdAt\" < :cutoff", run.fiscalCutoff(AUDIT_YEARS))),
                new Line(3, "Traces de téléchargement de plus d'un an",
                        count(run, "\"createdAt\" < :cutoff AND action IN (:downloads)", run.ago(0, DOWNLOAD_LOG_MONTHS))),
                new Line(4, "Événements de sécurité de plus de 12 mois",
                        count(run, "entity = 'Security' AND \"createdAt\" < :cutoff", run.ago(0, SECURITY_LOG_MONTHS))));
    }

    @Override
    public void purge(Run run) {
        run.jdbc().sql("""
                DELETE FROM "AuditLog"
                 WHERE "createdAt" < :audit
                    OR ("createdAt" < :downloads AND action IN (:actions))
                    OR ("createdAt" < :security AND entity = 'Security')
                """).param("audit", run.fiscalCutoff(AUDIT_YEARS)).param("downloads", run.ago(0, DOWNLOAD_LOG_MONTHS))
                .param("actions", DOWNLOADS).param("security", run.ago(0, SECURITY_LOG_MONTHS)).update();
    }

    @Override
    public void anonymize(Run run, List<Person> persons) {
        if (persons.isEmpty()) return;
        run.jdbc().sql("UPDATE \"AuditLog\" SET payload = NULL WHERE entity = 'Freelancer' AND \"entityId\" IN (:ids)")
                .param("ids", persons.stream().map(Person::freelancerId).toList()).update();
    }
}
