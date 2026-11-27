package com.freelancehub.referential.internal;

import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Role;
import java.time.LocalDate;

/**
 * Périmètres en SQL (portage de {@code missionScope} / {@code freelancerScope}). Fragments fixes choisis selon le
 * rôle ; les seules valeurs variables passent en paramètres nommés ({@code :scopeUser}, {@code :scopeSince}).
 */
final class Scope {

    /** Après la fin d'une collaboration, un manager garde l'accès à la fiche pendant 6 mois. */
    static final int MANAGER_ACCESS_AFTER_CONTRACT_MONTHS = 6;

    private Scope() {}

    /** Missions visibles (alias de table donné) : celles du manager, toutes pour Admin et Finance. */
    static String mission(CurrentUser user, String alias) {
        if (user.role() == Role.MANAGER) return alias + ".\"managerId\" = :scopeUser";
        if (user.is(Role.ADMIN, Role.FINANCE)) return "TRUE";
        return "FALSE";
    }

    /** Freelances visibles : contrat en cours ou terminé depuis moins de 6 mois sur une mission du manager. */
    static String freelancer(CurrentUser user, String alias) {
        if (user.is(Role.ADMIN, Role.FINANCE)) return "TRUE";
        return "EXISTS (SELECT 1 FROM \"Contract\" sc JOIN \"Mission\" sm ON sm.id = sc.\"missionId\" "
                + "WHERE sc.\"freelancerId\" = " + alias + ".id AND " + mission(user, "sm")
                + " AND sc.\"endDate\" >= :scopeSince)";
    }

    static LocalDate since() {
        return LocalDate.now(java.time.ZoneOffset.UTC).minusMonths(MANAGER_ACCESS_AFTER_CONTRACT_MONTHS);
    }
}
