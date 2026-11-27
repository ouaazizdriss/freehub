package com.freelancehub.referential.internal;

import com.freelancehub.shared.Purgeable;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Rétention du module referential (portage de {@code scripts/retention.ts}) : règle des comptes inactifs — compte
 * désactivé depuis 3 ans, pas encore anonymisé, et aucun contrat terminé depuis moins de 3 ans — et anonymisation de la
 * fiche (société, SIRET, intitulé). Comme les autres lectures du référentiel, la règle lit l'état du compte dans
 * {@code "User"} (écart R-02 documenté dans backend/README.md) ; seul identity anonymise le compte.
 */
@Component
class ReferentialRetention implements Purgeable {

    /** Comptes désactivés sans contrat depuis 3 ans : anonymisés. */
    static final int INACTIVE_ACCOUNT_YEARS = 3;
    static final String ANONYMOUS_DOMAIN = "@anonyme.invalid";

    @Override
    public String name() {
        return "referential";
    }

    @Override
    public List<Line> count(Run run) {
        return List.of(new Line(8, "Comptes désactivés à anonymiser", dormant(run).size()));
    }

    @Override
    public List<Person> dormant(Run run) {
        LocalDateTime cutoff = run.ago(INACTIVE_ACCOUNT_YEARS, 0);
        // Même requête que Prisma (filtre sur le compte joint, contrat comparé à la date du seuil).
        return run.jdbc().sql("""
                SELECT f.id, f."userId" FROM "Freelancer" f LEFT JOIN "User" u ON u.id = f."userId"
                 WHERE u.active = false AND u."deactivatedAt" < :cutoff AND u.email NOT LIKE ('%' || :domain)
                   AND u.id IS NOT NULL
                   AND NOT EXISTS (SELECT 1 FROM "Contract" c WHERE c."freelancerId" = f.id AND c."endDate" >= :cutoffDay)
                """).param("cutoff", cutoff).param("domain", ANONYMOUS_DOMAIN).param("cutoffDay", Run.day(cutoff))
                .query((rs, i) -> new Person(rs.getString(1), rs.getString(2))).list();
    }

    @Override
    public void anonymize(Run run, List<Person> persons) {
        if (persons.isEmpty()) return;
        run.jdbc().sql("""
                UPDATE "Freelancer" SET company = NULL, siret = NULL, "jobTitle" = '—', "updatedAt" = now()
                 WHERE id IN (:ids)
                """).param("ids", persons.stream().map(Person::freelancerId).toList()).update();
    }
}
