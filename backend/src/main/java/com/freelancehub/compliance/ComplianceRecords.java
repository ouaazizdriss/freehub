package com.freelancehub.compliance;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** API du module compliance pour l'export RGPD (gdpr, E7) : pièces justificatives et signature d'un freelance. */
public interface ComplianceRecords {

    /**
     * Pièces (métadonnées, ordre de la table comme Prisma) et signature courante avec son image, pour le freelance
     * lui-même ou l'Admin ({@code CurrentUser.requirePersonalDataOf}).
     */
    PersonalData personalData(String freelancerId);

    /** {@code signature} : nulle si le freelance n'en a pas déposé. */
    record PersonalData(List<Document> documents, SignatureImage signature) {}

    record Document(String id, String kind, LocalDate expiresAt, String fileName, Instant uploadedAt) {}

    /** {@code png} : nul si le fichier n'est plus dans le stockage. */
    record SignatureImage(Instant uploadedAt, byte[] png) {}
}
