package com.freelancehub.referential;

import com.freelancehub.shared.CurrentUser;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

/** API du module referential pour les autres modules (absence, compliance, timesheet…). */
public interface Referential {

    /** Imputations d'un freelance sur un mois (une par bon de commande). */
    List<Assignment> assignmentsForMonth(String freelancerId, YearMonth month);

    /**
     * Contrats qui touchent le mois, dans le périmètre de l'utilisateur : le freelance lui-même ; les missions du
     * manager ; tout pour Admin et Finance. Hors freelance, seulement les comptes actifs.
     */
    List<ContractPeriod> contractsInMonth(CurrentUser viewer, YearMonth month);

    /** Managers actifs des missions où le freelance a un contrat qui touche la période. */
    List<Contact> managersOf(String freelancerId, LocalDate start, LocalDate end);

    /** Le freelance est-il dans le périmètre de l'utilisateur (fiche, pièces) ? */
    boolean freelancerVisible(CurrentUser viewer, String freelancerId);

    /** Nom affiché d'un freelance (pour les messages). */
    String freelancerName(String freelancerId);

    /** Premier début et dernière fin de contrat d'un freelance (bornes de navigation de l'écran de saisie). */
    Optional<ContractSpan> contractSpan(String freelancerId);

    // Lectures système pour les e-mails (notification, E6) : appelées après commit, sans utilisateur ; jamais
    // exposées telles quelles par un contrôleur.

    /** Mission d'un bon de commande et son manager (e-mails de soumission et de décision). */
    Optional<PurchaseOrderMission> purchaseOrderMission(String purchaseOrderId);

    /** Nom et e-mail du titulaire d'une fiche freelance. */
    Optional<Contact> freelancerContact(String freelancerId);

    /**
     * CRA attendus sur un mois (portage d'{@code expectedTimesheets}, périmètre complet) : un par couple (freelance,
     * BC) dont le contrat et le BC de sa mission se recouvrent dans le mois ; comptes actifs seulement.
     */
    List<ExpectedTimesheet> expectedTimesheets(YearMonth month);

    /**
     * Export RGPD (gdpr) : fiche du freelance et ses contrats, pour lui-même ou l'Admin
     * ({@code CurrentUser.requirePersonalDataOf}) ; vide si la fiche n'existe pas.
     */
    Optional<PersonalData> personalData(String freelancerId);

    record PersonalData(String id, String userId, String jobTitle, String company, String siret, Instant createdAt,
                        List<ContractData> contracts) {}

    record ContractData(LocalDate startDate, LocalDate endDate, int dailyRateCents, int overtimeHourlyRateCents,
                        int onCallRateCents, String currency, String missionName) {}

    record Contact(String name, String email) {}

    record ContractSpan(LocalDate firstStart, LocalDate lastEnd) {}

    record PurchaseOrderMission(String missionName, Contact manager, boolean managerActive) {}

    record ExpectedTimesheet(String freelancerId, String freelancerName, String email, String missionName,
                             String purchaseOrderId) {}
}
