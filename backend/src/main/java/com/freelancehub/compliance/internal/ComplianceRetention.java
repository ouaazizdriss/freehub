package com.freelancehub.compliance.internal;

import com.freelancehub.platform.FileStorage;
import com.freelancehub.shared.Purgeable;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Rétention du module compliance (portage de {@code scripts/retention.ts}) : pièces justificatives supprimées 5 ans
 * après leur expiration (ou leur dépôt si elles n'expirent pas), avec leur fichier ; fichiers orphelins du stockage
 * (signatures remplacées jamais figées, pièces dont la ligne a disparu) après un délai de grâce de 24 h ; signature et
 * pièces d'une personne anonymisée supprimées, l'image de la signature seulement si aucun CRA conservé ne l'a figée.
 * Les fichiers ne sont supprimés qu'après validation de la purge, clé de stockage contrôlée.
 */
@Component
class ComplianceRetention implements Purgeable {

    static final int DOCUMENT_YEARS_AFTER_EXPIRY = 5;
    /** Dépôts en cours : un fichier non encore enregistré en base n'est jamais orphelin avant ce délai. */
    static final long ORPHAN_GRACE_HOURS = 24;

    private final FileStorage storage;

    ComplianceRetention(FileStorage storage) {
        this.storage = storage;
    }

    @Override
    public String name() {
        return "compliance";
    }

    /** Pièces expirées depuis 5 ans, ou sans expiration (Kbis) déposées depuis 5 ans. */
    private static final String EXPIRED_DOCUMENTS =
            "(\"expiresAt\" < :cutoffDay OR (\"expiresAt\" IS NULL AND \"uploadedAt\" < :cutoff))";

    @Override
    public List<Line> count(Run run) {
        LocalDateTime cutoff = run.ago(DOCUMENT_YEARS_AFTER_EXPIRY, 0);
        int documents = run.jdbc().sql("SELECT count(*) FROM \"FreelancerDocument\" WHERE " + EXPIRED_DOCUMENTS)
                .param("cutoffDay", Run.day(cutoff)).param("cutoff", cutoff).query(Integer.class).single();
        List<String> orphans = orphans(run);
        // Supprimés après validation de la purge (mode application) ; la liste est celle constatée avant la purge.
        orphans.forEach(run::deleteFileAfterCommit);
        return List.of(new Line(7, "Pièces expirées depuis plus de 5 ans", documents),
                new Line(9, "Fichiers orphelins (signatures, pièces)", orphans.size()));
    }

    /** Fichiers qu'aucune ligne ne référence, modifiés depuis plus de 24 h. */
    private List<String> orphans(Run run) {
        Set<String> referenced = run.referencedFiles();
        Instant before = run.now().minus(ORPHAN_GRACE_HOURS, ChronoUnit.HOURS);
        return List.of("signatures", "documents").stream().flatMap(folder -> storage.list(folder).stream())
                .filter(e -> !referenced.contains(e.key()) && e.modified().isBefore(before))
                .map(FileStorage.Entry::key).toList();
    }

    @Override
    public void purge(Run run) {
        LocalDateTime cutoff = run.ago(DOCUMENT_YEARS_AFTER_EXPIRY, 0);
        run.jdbc().sql("DELETE FROM \"FreelancerDocument\" WHERE " + EXPIRED_DOCUMENTS + " RETURNING \"fileKey\"")
                .param("cutoffDay", Run.day(cutoff)).param("cutoff", cutoff).query(String.class).list().stream()
                .filter(Objects::nonNull).forEach(run::deleteFileAfterCommit);
    }

    @Override
    public void anonymize(Run run, List<Person> persons) {
        if (persons.isEmpty()) return;
        List<String> ids = persons.stream().map(Person::freelancerId).toList();
        List<String> signatures = run.jdbc().sql("DELETE FROM \"Signature\" WHERE \"freelancerId\" IN (:ids) RETURNING \"fileKey\"")
                .param("ids", ids).query(String.class).list();
        run.jdbc().sql("DELETE FROM \"FreelancerDocument\" WHERE \"freelancerId\" IN (:ids) RETURNING \"fileKey\"")
                .param("ids", ids).query(String.class).list().stream()
                .filter(Objects::nonNull).forEach(run::deleteFileAfterCommit);
        // Image supprimée seulement si elle n'est figée sur aucun CRA conservé (état de la transaction, après la purge).
        Set<String> referenced = run.referencedFiles();
        signatures.stream().filter(k -> !referenced.contains(k)).forEach(run::deleteFileAfterCommit);
    }

    @Override
    public Set<String> referencedFiles(Run run) {
        Set<String> keys = new HashSet<>(run.jdbc().sql("SELECT \"fileKey\" FROM \"Signature\"").query(String.class).list());
        keys.addAll(run.jdbc().sql("SELECT \"fileKey\" FROM \"FreelancerDocument\" WHERE \"fileKey\" IS NOT NULL")
                .query(String.class).list());
        return keys;
    }
}
