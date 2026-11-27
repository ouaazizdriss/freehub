package com.freelancehub.notification.internal;

import com.freelancehub.absence.AbsenceEvents.AbsenceCancelled;
import com.freelancehub.absence.AbsenceEvents.AbsenceDeclared;
import com.freelancehub.identity.Account;
import com.freelancehub.identity.Accounts;
import com.freelancehub.identity.IdentityEvents.AccountLinked;
import com.freelancehub.referential.Referential;
import com.freelancehub.referential.Referential.Contact;
import com.freelancehub.referential.Referential.PurchaseOrderMission;
import com.freelancehub.timesheet.TimesheetEvents.TimesheetRejected;
import com.freelancehub.timesheet.TimesheetEvents.TimesheetSubmitted;
import com.freelancehub.timesheet.TimesheetEvents.TimesheetValidated;
import com.freelancehub.timesheet.Timesheets;
import com.freelancehub.timesheet.Timesheets.TimesheetRef;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/**
 * E-mails des événements métier, après commit (remplace les {@code after(() => sendMail(…))} des Server Actions).
 * Chaque écoute est enregistrée dans {@code event_publication} dans la transaction de l'émetteur : une action annulée
 * n'envoie rien ; un envoi en échec lève {@link MailNotSent}, la publication reste à reprendre (au moins une fois).
 * <p>
 * Les destinataires et libellés sont relus par l'API des modules au moment du traitement (catalogue 2.5, Q-29), hors
 * transaction ({@code NOT_SUPPORTED}) : aucune connexion n'est retenue pendant le dialogue SMTP. Identifiants
 * d'écoute explicites : ils sont stockés avec chaque publication en attente et ne doivent plus changer (2.5, V-03).
 * <p>
 * Seul expéditeur des e-mails (E8b) : actifs par défaut ; {@code freelancehub.notification.enabled=false} les retire
 * (tests, profils migrate et retention), refusé en production.
 */
@Component
@ConditionalOnBooleanProperty(name = "freelancehub.notification.enabled", matchIfMissing = true)
class MailListeners {

    private static final Logger log = LoggerFactory.getLogger(MailListeners.class);

    private final Mailer mailer;
    private final MailTemplates templates;
    private final Referential referential;
    private final Timesheets timesheets;
    private final Accounts accounts;

    MailListeners(Mailer mailer, MailTemplates templates, Referential referential, Timesheets timesheets, Accounts accounts) {
        this.mailer = mailer;
        this.templates = templates;
        this.referential = referential;
        this.timesheets = timesheets;
        this.accounts = accounts;
    }

    /** Managers des missions en cours sur la période (liste figée à la déclaration, comme la réponse de l'API). */
    @ApplicationModuleListener(id = "notification.absence-declared", propagation = Propagation.NOT_SUPPORTED)
    void on(AbsenceDeclared e) {
        deliver("AbsenceDeclared " + e.absenceId(), e.managers().stream()
                .map(m -> templates.absenceDeclared(m.email(), m.name(), e.freelancerName(), e.kind(), e.start(), e.end()))
                .toList());
    }

    @ApplicationModuleListener(id = "notification.absence-cancelled", propagation = Propagation.NOT_SUPPORTED)
    void on(AbsenceCancelled e) {
        deliver("AbsenceCancelled " + e.absenceId(), e.managers().stream()
                .map(m -> templates.absenceCancelled(m.email(), m.name(), e.freelancerName(), e.kind(), e.start(), e.end()))
                .toList());
    }

    /** Manager de la mission du BC, s'il est actif (comme {@code notifyManager()} de {@code cra/actions.ts}). */
    @ApplicationModuleListener(id = "notification.timesheet-submitted", propagation = Propagation.NOT_SUPPORTED)
    void on(TimesheetSubmitted e) {
        Optional<PurchaseOrderMission> po = referential.purchaseOrderMission(e.purchaseOrderId());
        if (po.isEmpty() || !po.get().managerActive()) {
            log.info("[mail] TimesheetSubmitted {} : pas de manager actif, aucun e-mail", e.timesheetId());
            return;
        }
        Contact manager = po.get().manager();
        deliver("TimesheetSubmitted " + e.timesheetId(), List.of(templates.timesheetSubmitted(manager.email(),
                manager.name(), referential.freelancerName(e.freelancerId()), Fr.month(e.month()), po.get().missionName())));
    }

    @ApplicationModuleListener(id = "notification.timesheet-validated", propagation = Propagation.NOT_SUPPORTED)
    void on(TimesheetValidated e) {
        decision("TimesheetValidated " + e.timesheetId(), e.timesheetId(), e.actorId(),
                d -> templates.timesheetValidated(d.to().email(), d.to().name(), d.month(), d.mission(), d.decidedBy()));
    }

    @ApplicationModuleListener(id = "notification.timesheet-rejected", propagation = Propagation.NOT_SUPPORTED)
    void on(TimesheetRejected e) {
        decision("TimesheetRejected " + e.timesheetId(), e.timesheetId(), e.actorId(),
                d -> templates.timesheetRejected(d.to().email(), d.to().name(), d.month(), d.mission(), e.reason(),
                        d.decidedBy()));
    }

    /**
     * Première connexion Entra (ADR-0030) : le titulaire du compte est prévenu, une liaison qu'il n'a pas faite est
     * visible tout de suite. Adresse relue par l'API d'identity au traitement.
     */
    @ApplicationModuleListener(id = "notification.account-linked", propagation = Propagation.NOT_SUPPORTED)
    void on(AccountLinked e) {
        Optional<Account> account = accounts.find(e.userId());
        if (account.isEmpty()) {
            log.info("[mail] AccountLinked {} : compte introuvable, aucun e-mail", e.userId());
            return;
        }
        deliver("AccountLinked " + e.userId(), List.of(templates.accountLinked(account.get().email(), account.get().name())));
    }

    private record Decision(Contact to, String month, String mission, String decidedBy) {}

    /** Décision : e-mail au titulaire du CRA (mois et mission du CRA, nom du décideur). */
    private void decision(String what, String timesheetId, String actorId, Function<Decision, Mail> mail) {
        Optional<TimesheetRef> ts = timesheets.find(timesheetId);
        Optional<Contact> to = ts.flatMap(t -> referential.freelancerContact(t.freelancerId()));
        Optional<PurchaseOrderMission> po = ts.flatMap(t -> referential.purchaseOrderMission(t.purchaseOrderId()));
        if (to.isEmpty() || po.isEmpty()) {
            log.info("[mail] {} : CRA introuvable, aucun e-mail", what);
            return;
        }
        String decidedBy = actorId == null ? "" : accounts.find(actorId).map(Account::name).orElse("");
        deliver(what, List.of(mail.apply(new Decision(to.get(), Fr.month(ts.get().month()), po.get().missionName(), decidedBy))));
    }

    /** Tous les destinataires sont tentés ; un échec à reprendre laisse la publication en échec (nouvel essai complet). */
    private void deliver(String what, List<Mail> mails) {
        int failed = 0;
        for (Mail mail : mails) if (mailer.send(mail) == Mailer.Outcome.FAILED) failed++;
        if (failed > 0)
            throw new MailNotSent(what + " : " + failed + " e-mail(s) sur " + mails.size() + " non envoyé(s), nouvel essai plus tard");
    }
}
