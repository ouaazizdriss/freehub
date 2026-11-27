package com.freelancehub.notification.internal;

import java.time.LocalDate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Modèles de messages, identiques à l'octet près à ceux de l'ancienne implémentation Next.js ({@code src/lib/notify.ts},
 * supprimée en E8b) ; vérifié par {@code MailTemplatesGoldenTest} sur les cas qu'elle a produits, figés depuis. Textes
 * construits par concaténation (jamais de gabarit de formatage : un nom contenant « % » ou « {} » reste tel quel).
 */
@Component
class MailTemplates {

    private static final String SIGNATURE = "\n\n— Freelance Hub";

    private final String base;

    MailTemplates(@Value("${freelancehub.app-url:http://localhost:3000}") String appUrl) {
        this.base = appUrl.replaceAll("/+\\z", "");
    }

    /** {@code appUrl(path)} : URL publique sans « / » final, suivie du chemin. */
    String appUrl(String path) {
        return base + path;
    }

    Mail timesheetValidated(String to, String name, String month, String mission, String decidedBy) {
        return new Mail(to, "CRA " + month + " validé",
                "Bonjour " + name + ",\n\nVotre CRA de " + month + " (" + mission + ") a été validé par " + decidedBy
                        + ".\nConsultez-le dans Freelance Hub : " + appUrl("/cra") + SIGNATURE);
    }

    Mail timesheetRejected(String to, String name, String month, String mission, String reason, String decidedBy) {
        return new Mail(to, "CRA " + month + " : correction demandée",
                "Bonjour " + name + ",\n\n" + decidedBy + " demande une correction de votre CRA de " + month + " ("
                        + mission + ") :\n\n« " + reason + " »\n\nCorrigez puis soumettez à nouveau : " + appUrl("/cra")
                        + SIGNATURE);
    }

    Mail timesheetSubmitted(String to, String managerName, String freelancer, String month, String mission) {
        return new Mail(to, "CRA " + month + " de " + freelancer + " à valider",
                "Bonjour " + managerName + ",\n\n" + freelancer + " a soumis son CRA de " + month + " (" + mission
                        + ").\nFile de validation : " + appUrl("/validation") + SIGNATURE);
    }

    /** Relance : {@code J-3} (rappel avant l'échéance), sinon avis de retard. */
    Mail reminder(String to, String name, String month, String deadline, String kind) {
        return "J-3".equals(kind)
                ? new Mail(to, "Rappel : CRA " + month + " à déposer avant le " + deadline,
                        "Bonjour " + name + ",\n\nVotre CRA de " + month + " est à déposer avant le " + deadline
                                + ".\nSaisir et soumettre : " + appUrl("/cra") + SIGNATURE)
                : new Mail(to, "CRA " + month + " en retard",
                        "Bonjour " + name + ",\n\nL'échéance du " + deadline + " est passée et votre CRA de " + month
                                + " n'a pas été soumis.\nMerci de le déposer au plus vite : " + appUrl("/cra") + SIGNATURE);
    }

    /** Alerte au titulaire d'un compte lié à son identité Microsoft (première connexion Entra, {@code src/auth.ts}). */
    Mail accountLinked(String to, String name) {
        return new Mail(to, "Votre compte Freelance Hub a été associé à votre identité Microsoft",
                "Bonjour " + name + ",\n\nVotre compte Freelance Hub vient d'être associé à votre identité Microsoft. Si vous "
                        + "n'êtes pas à l'origine de cette connexion, prévenez immédiatement l'administrateur." + SIGNATURE);
    }

    Mail absenceDeclared(String to, String managerName, String freelancer, String kind, LocalDate start, LocalDate end) {
        return absence(to, managerName, "Absence déclarée : " + freelancer,
                freelancer + " a déclaré : " + Fr.absenceLabel(kind) + " du " + Fr.longDate(start) + " au "
                        + Fr.longDate(end) + ".");
    }

    Mail absenceCancelled(String to, String managerName, String freelancer, String kind, LocalDate start, LocalDate end) {
        return absence(to, managerName, "Absence annulée : " + freelancer,
                "L'absence de " + freelancer + " (" + Fr.absenceLabel(kind) + " du " + Fr.longDate(start) + " au "
                        + Fr.longDate(end) + ") a été annulée.");
    }

    private Mail absence(String to, String managerName, String subject, String body) {
        return new Mail(to, subject, "Bonjour " + managerName + ",\n\n" + body + "\nPlan de charge : " + appUrl("/absences")
                + SIGNATURE);
    }
}
