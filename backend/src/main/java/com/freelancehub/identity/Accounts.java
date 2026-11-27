package com.freelancehub.identity;

import com.freelancehub.shared.Role;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** API du module identity : comptes, rôles et révocation des sessions. */
public interface Accounts {

    Optional<Account> find(String userId);

    /** Comptes actifs d'un rôle (choix d'un manager, destinataires d'e-mails…). */
    List<Account> activeWithRole(Role role);

    /**
     * Crée un compte. E-mail en minuscules, unique ;
     * {@link com.freelancehub.shared.ApiException.Conflict} s'il existe déjà.
     */
    String create(String name, String email, Role role);

    /** Met à jour nom et e-mail ({@code Conflict} si l'e-mail est déjà pris). */
    void rename(String userId, String name, String email);

    /** Active ou désactive le compte ; dans les deux cas les sessions en cours sont révoquées (ADR-0024). */
    void setActive(String userId, boolean active);

    /** Révoque toutes les sessions en cours (déconnexion, changement de droits). */
    void revokeSessions(String userId);

    /** Export RGPD (gdpr) : le compte, pour son titulaire ou l'Admin ({@code CurrentUser.requirePersonalDataOf}). */
    Optional<PersonalData> personalData(String userId);

    record PersonalData(String name, String email, Role role, boolean active, Instant createdAt) {}
}
