package com.freelancehub.timesheet;

import com.freelancehub.shared.CurrentUser;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

/** API du module timesheet pour les documents (E5) : CRA scellés et vérification des codes d'authenticité. */
public interface SealedTimesheets {

    /**
     * Document d'un CRA dans le périmètre de l'utilisateur ({@code documentScope}) : le freelance titulaire
     * (brouillon compris) ; un profil de pilotage dans son périmètre, jamais un brouillon. Un CRA soumis ou validé
     * sans code (données anciennes) est scellé à la volée.
     */
    Optional<SealedDocument> load(CurrentUser user, String timesheetId);

    /** Documents des CRA soumis et validés d'un mois, dans le périmètre (export mensuel). */
    List<SealedDocument> month(CurrentUser user, YearMonth month);

    /** Format d'un code d'authenticité (CRA-MMAA-PO-CLÉ), à valider avant toute requête en base (API-SEC-06). */
    static boolean isCodeFormat(String code) {
        return code != null && com.freelancehub.timesheet.internal.sealing.AuthCodes.PATTERN.matcher(code).matches();
    }

    /** Vérification publique d'un code : recalcul depuis la base, secrets courant et précédents. */
    Optional<Verification> verify(String code);

    /** {@code current} : document en vigueur ; {@code superseded} : PDF provisoire d'un CRA validé depuis. */
    record Verification(String kind, SealedDocument document, boolean intact) {}
}
