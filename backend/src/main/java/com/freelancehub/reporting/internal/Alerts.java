package com.freelancehub.reporting.internal;

import com.freelancehub.calendar.BusinessCalendar;
import com.freelancehub.referential.Health;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Alertes du tableau de bord : portage de {@code buildAlerts} ({@code src/lib/domain/alerts.ts}), mêmes seuils (ceux de
 * {@link Health}), mêmes libellés, même ordre (gravité, puis ordre d'apparition).
 */
final class Alerts {

    private Alerts() {}

    /** {@code href} : lien vers la fiche ou le portefeuille filtré, ou {@code null}. */
    record Alert(String level, String kind, String title, String detail, String href) {}

    record PurchaseOrder(String number, String mission, int budgetHalfDays, int consumedHalfDays) {}

    record Contract(String freelancer, String freelancerId, String mission, LocalDate endDate) {}

    record Documents(String freelancer, String freelancerId, Map<String, String> states) {}

    record Late(String freelancer, String freelancerId, String mission) {}

    private static final List<String> LEVELS = List.of("danger", "warning", "info");

    static List<Alert> build(LocalDate today, List<PurchaseOrder> purchaseOrders, List<Contract> contracts,
                             List<Documents> documents, List<Late> late, String closingLabel) {
        List<Alert> alerts = new ArrayList<>();

        for (PurchaseOrder po : purchaseOrders) {
            String level = Health.poLevel(po.budgetHalfDays(), po.consumedHalfDays());
            if (level.equals("ok")) continue;
            double ratio = Health.poRatio(po.budgetHalfDays(), po.consumedHalfDays());
            boolean exceeded = level.equals("exceeded");
            alerts.add(new Alert(exceeded ? "danger" : "warning", exceeded ? "PO_EXCEEDED" : "PO_TIGHT",
                    po.number() + " " + (exceeded ? "dépassé" : "tendu"),
                    po.mission() + " : " + (Double.isFinite(ratio) ? String.valueOf(Math.round(ratio * 100)) : "—")
                            + " % du budget consommé.", null));
        }

        record Ending(Contract contract, long left) {}
        List<Ending> ending = contracts.stream()
                .map(c -> new Ending(c, BusinessCalendar.daysBetween(today, c.endDate())))
                .filter(e -> e.left() >= 0 && e.left() <= Health.ENDING_SOON_DAYS)
                .sorted(Comparator.comparingLong(Ending::left)) // tri stable, comme Array.prototype.sort
                .toList();
        for (Ending e : ending) {
            alerts.add(new Alert(e.left() <= 7 ? "danger" : "warning", "CONTRACT_ENDING", "Fin de mission dans " + e.left() + " j",
                    e.contract().freelancer() + " — " + e.contract().mission() + ".", "/freelances/" + e.contract().freelancerId()));
        }

        List<Documents> expired = documents.stream()
                .filter(d -> d.states().values().stream().anyMatch(s -> s.equals("expired") || s.equals("missing"))).toList();
        if (!expired.isEmpty()) {
            int n = expired.size();
            String s = n > 1 ? "s" : "";
            alerts.add(new Alert("danger", "DOCS_EXPIRED", n + " dossier" + s + " documentaire" + s + " incomplet" + s,
                    "Pièce manquante ou expirée : " + list(expired.stream().map(Documents::freelancer).toList()) + ".",
                    "/freelances?filtre=DOCS_KO"));
        }
        List<Documents> expiring = documents.stream()
                .filter(d -> !expired.contains(d) && d.states().values().stream().anyMatch(s -> s.equals("expiring"))).toList();
        if (!expiring.isEmpty()) {
            alerts.add(new Alert("info", "DOCS_EXPIRING", "Pièces bientôt expirées",
                    "À renouveler sous " + Health.DOCUMENT_EXPIRING_DAYS + " j : "
                            + list(expiring.stream().map(Documents::freelancer).toList()) + ".", null));
        }

        if (!late.isEmpty()) {
            alerts.add(new Alert("danger", "CRA_LATE", late.size() + " CRA en retard",
                    closingLabel + " non déposé : " + list(late.stream().map(Late::freelancer).toList()) + ".", null));
        }

        return alerts.stream().sorted(Comparator.comparingInt(a -> LEVELS.indexOf(a.level()))).toList();
    }

    /** Trois noms au plus, puis « et N autre(s) ». */
    static String list(List<String> names) {
        int max = 3;
        return names.size() <= max ? String.join(", ", names)
                : String.join(", ", names.subList(0, max)) + " et " + (names.size() - max) + " autre(s)";
    }
}
