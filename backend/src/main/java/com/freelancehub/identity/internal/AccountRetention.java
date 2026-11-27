package com.freelancehub.identity.internal;

import com.freelancehub.shared.Purgeable;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Rétention du module identity (portage de {@code scripts/retention.ts}) : comptes des personnes inactives anonymisés
 * (nom, e-mail, liaison Entra), sessions révoquées (version et borne de révocation). Les personnes sont désignées par la règle du référentiel
 * (désactivées depuis 3 ans et sans contrat depuis 3 ans). Les CRA conservés gardent leur instantané (noms figés).
 */
@Component
class AccountRetention implements Purgeable {

    static final String ANONYMOUS_NAME = "Ancien freelance";

    @Override
    public String name() {
        return "identity";
    }

    @Override
    public List<Line> count(Run run) {
        return List.of();
    }

    @Override
    public void anonymize(Run run, List<Person> persons) {
        if (persons.isEmpty()) return;
        run.jdbc().sql("""
                UPDATE "User" SET name = :name, email = 'anonyme+' || id || '@anonyme.invalid', "entraOid" = NULL,
                       "sessionVersion" = "sessionVersion" + 1, "sessionsRevokedAt" = now(), "updatedAt" = now()
                 WHERE id IN (:ids)
                """).param("name", ANONYMOUS_NAME).param("ids", persons.stream().map(Person::userId).toList()).update();
    }
}
