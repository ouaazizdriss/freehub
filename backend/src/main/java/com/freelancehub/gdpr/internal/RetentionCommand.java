package com.freelancehub.gdpr.internal;

import com.freelancehub.gdpr.internal.RetentionPurge.Report;
import com.freelancehub.shared.Purgeable.Line;
import java.io.PrintStream;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Commande d'exploitation de la purge RGPD (profil {@code retention}, sans serveur web ni profil prod), qui remplace
 * l'ancien {@code npm run retention} : simulation par défaut, {@code --apply} pour exécuter. Affiche le tableau des
 * comptes puis le processus s'arrête ({@code FreelanceHubApplication}). Voir backend/README.md, « Purge RGPD ».
 */
@Component
@Profile("retention")
class RetentionCommand implements ApplicationRunner {

    private final RetentionPurge purge;

    RetentionCommand(RetentionPurge purge) {
        this.purge = purge;
    }

    @Override
    public void run(ApplicationArguments args) {
        Report report = purge.run(args.containsOption("apply"));
        print(report, System.out);
    }

    static void print(Report report, PrintStream out) {
        int width = report.lines().stream().mapToInt(l -> l.label().length()).max().orElse(0);
        for (Line l : report.lines()) out.printf("%-" + width + "s  %d%n", l.label(), l.count());
        if (report.applied()) {
            out.printf("Purge appliquée. Fichiers supprimés : %d%s%n", report.filesRemoved(),
                    report.filesFailed() > 0 ? " (" + report.filesFailed() + " en échec, repris au prochain passage)" : "");
        } else {
            out.println("Simulation : rien n'a été modifié. Relancer avec --apply pour exécuter.");
        }
    }
}
