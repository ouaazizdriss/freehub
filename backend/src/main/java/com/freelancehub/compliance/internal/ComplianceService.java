package com.freelancehub.compliance.internal;

import com.freelancehub.compliance.ComplianceEvents;
import com.freelancehub.compliance.ComplianceRecords;
import com.freelancehub.compliance.Signatures;
import com.freelancehub.platform.FileStorage;
import com.freelancehub.platform.RateLimits;
import com.freelancehub.referential.Referential;
import com.freelancehub.shared.ApiException;
import com.freelancehub.shared.Checks;
import com.freelancehub.shared.CurrentUser;
import com.freelancehub.shared.Ids;
import com.freelancehub.shared.Role;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Signature et pièces justificatives (portage de {@code signature-actions.ts} et d'{@code uploadDocument}). */
@Service
class ComplianceService implements Signatures, ComplianceRecords {

    static final int MAX_SIGNATURE_BYTES = 1024 * 1024;
    static final int MAX_DOCUMENT_BYTES = 4 * 1024 * 1024;
    static final int UPLOADS_PER_HOUR = 20;
    /** Validité maximale crédible par type de pièce, en mois à compter du dépôt. */
    static final Map<String, Integer> MAX_VALIDITY_MONTHS = Map.of("URSSAF", 6, "INSURANCE", 13, "KBIS", 12, "OTHER", 60);
    static final List<String> ALLOWED_TYPES = List.of("application/pdf", "image/png", "image/jpeg");

    private final JdbcClient jdbc;
    private final FileStorage storage;
    private final RateLimits rateLimits;
    private final Referential referential;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final ImageSlots imageSlots = new ImageSlots(ImageSlots.PERMITS, ImageSlots.WAIT);

    ComplianceService(JdbcClient jdbc, FileStorage storage, RateLimits rateLimits, Referential referential,
                      ApplicationEventPublisher events, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.rateLimits = rateLimits;
        this.referential = referential;
        this.events = events;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Override
    public Optional<String> currentKey(String freelancerId) {
        return jdbc.sql("SELECT \"fileKey\" FROM \"Signature\" WHERE \"freelancerId\" = :id").param("id", freelancerId)
                .query(String.class).optional();
    }

    @Override
    public Optional<java.time.Instant> uploadedAt(String freelancerId) {
        return jdbc.sql("SELECT \"uploadedAt\" FROM \"Signature\" WHERE \"freelancerId\" = :id").param("id", freelancerId)
                .query((rs, i) -> rs.getTimestamp(1).toInstant()).optional();
    }

    @Override
    @Transactional(readOnly = true)
    public PersonalData personalData(String freelancerId) {
        CurrentUser.get().requirePersonalDataOf(freelancerId, null);
        List<Document> documents = jdbc.sql("""
                SELECT id, kind::text AS kind, "expiresAt", "fileName", "uploadedAt" FROM "FreelancerDocument"
                 WHERE "freelancerId" = :id
                """).param("id", freelancerId)
                .query((rs, i) -> new Document(rs.getString("id"), rs.getString("kind"),
                        rs.getObject("expiresAt", LocalDate.class), rs.getString("fileName"),
                        rs.getTimestamp("uploadedAt").toInstant())).list();
        record S(Instant uploadedAt, String key) {}
        SignatureImage signature = jdbc.sql("SELECT \"uploadedAt\", \"fileKey\" FROM \"Signature\" WHERE \"freelancerId\" = :id")
                .param("id", freelancerId).query((rs, i) -> new S(rs.getTimestamp(1).toInstant(), rs.getString(2)))
                .optional().map(s -> new SignatureImage(s.uploadedAt(), storage.get(s.key()).orElse(null))).orElse(null);
        return new PersonalData(documents, signature);
    }

    // ---------- Signature ----------

    /**
     * Dépôt de la signature du freelance (PNG/JPG ≤ 1 Mo), réencodée en PNG. L'ancienne image n'est jamais
     * supprimée ici : un CRA soumis peut l'avoir figée (nettoyage par la rétention).
     * Le décodage (borné en taille et en concurrence, E8-SEC-05) précède la transaction : une attente ou un décodage ne
     * retient aucune connexion à la base. Le fichier, la ligne et l'événement d'audit sont écrits dans une transaction.
     */
    void uploadSignature(byte[] input) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE);
        if (!rateLimits.allow(RateLimits.Limit.SIGNATURE_UPLOAD, user.id()))
            throw new ApiException.Validation("Trop de dépôts : réessayez dans une heure.");
        if (input == null || input.length == 0) throw new ApiException.Validation("Choisissez une image.");
        if (input.length > MAX_SIGNATURE_BYTES) throw new ApiException.Validation("Image trop lourde (1 Mo maximum).");
        byte[] png = imageSlots.run(() -> SignatureImages.normalize(input));
        if (user.freelancerId() == null) throw new ApiException.Validation("Fiche freelance introuvable.");
        transactions.executeWithoutResult(status -> {
            String key = FileStorage.newKey("signatures", "png");
            storage.put(key, png);
            jdbc.sql("""
                    INSERT INTO "Signature" (id, "freelancerId", "fileKey", "mimeType")
                    VALUES (:id, :f, :key, 'image/png')
                    ON CONFLICT ("freelancerId") DO UPDATE SET "fileKey" = :key, "mimeType" = 'image/png', "uploadedAt" = now()
                    """).param("id", Ids.newId()).param("f", user.freelancerId()).param("key", key).update();
            events.publishEvent(new ComplianceEvents.SignatureReplaced(user.id(), user.freelancerId(), key));
        });
    }

    /** Signature du freelance connecté (jamais celle d'un autre). */
    Optional<byte[]> mySignature() {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE);
        if (user.freelancerId() == null) return Optional.empty();
        return currentKey(user.freelancerId()).flatMap(storage::get);
    }

    // ---------- Pièces justificatives ----------

    record Sniffed(String mime, String ext) {}

    /** Type réel d'après les premiers octets (le type déclaré par le navigateur n'est pas fiable). */
    static Sniffed sniff(byte[] b) {
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-')
            return new Sniffed("application/pdf", "pdf");
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 0x50 && b[2] == 0x4e && b[3] == 0x47 && b[4] == 0x0d
                && b[5] == 0x0a && b[6] == 0x1a && b[7] == 0x0a) return new Sniffed("image/png", "png");
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF)
            return new Sniffed("image/jpeg", "jpg");
        return null;
    }

    /** Dépôt d'une pièce : par le freelance pour lui-même, ou par l'admin pour n'importe quel freelance. */
    @Transactional
    String uploadDocument(String freelancerIdParam, String kind, String expiresAtRaw, String originalName, byte[] bytes) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE, Role.ADMIN);
        Checks c = new Checks();
        c.require(MAX_VALIDITY_MONTHS.containsKey(kind == null ? "" : kind), "kind", "Type de pièce invalide");
        String expiresTrim = Checks.trim(expiresAtRaw);
        LocalDate expiresAt = expiresTrim.isEmpty() ? null : Checks.parseDate(expiresTrim);
        c.require(expiresTrim.isEmpty() || expiresAt != null, "expiresAt", "Date invalide");
        if (!c.has("kind") && !c.has("expiresAt")) {
            if (expiresAt == null) {
                c.require(!("URSSAF".equals(kind) || "INSURANCE".equals(kind)), "expiresAt", "Date d'expiration obligatoire");
            } else {
                LocalDate today = LocalDate.now(java.time.ZoneOffset.UTC);
                int months = MAX_VALIDITY_MONTHS.get(kind);
                c.require(!expiresAt.isBefore(today), "expiresAt", "Pièce déjà expirée");
                c.require(expiresAt.isBefore(today) || !expiresAt.isAfter(today.plusMonths(months)), "expiresAt",
                        "Validité max. " + months + " mois pour ce type de pièce");
            }
        }
        c.throwIfAny();
        if (bytes == null || bytes.length == 0) throw Checks.fieldProblem("Choisissez un fichier.", "file", "Fichier obligatoire");
        if (bytes.length > MAX_DOCUMENT_BYTES) throw Checks.fieldProblem("Fichier trop lourd (4 Mo maximum).", "file", "4 Mo maximum");

        String freelancerId = user.role() == Role.FREELANCE ? user.freelancerId() : freelancerIdParam;
        boolean exists = freelancerId != null && jdbc.sql("SELECT count(*) FROM \"Freelancer\" WHERE id = :id")
                .param("id", freelancerId).query(Integer.class).single() > 0;
        if (!exists) throw new ApiException.Validation("Freelance introuvable.");

        int recent = jdbc.sql("""
                SELECT count(*) FROM "FreelancerDocument" WHERE "uploadedById" = :u AND "uploadedAt" >= :since
                """).param("u", user.id()).param("since", java.sql.Timestamp.from(Instant.now().minusSeconds(3600)))
                .query(Integer.class).single();
        if (recent >= UPLOADS_PER_HOUR) throw new ApiException.Validation("Trop de dépôts en une heure : réessayez plus tard.");

        Sniffed type = sniff(bytes);
        if (type == null) throw Checks.fieldProblem("Formats acceptés : PDF, PNG, JPG.", "file", "PDF, PNG ou JPG");

        String key = FileStorage.newKey("documents", type.ext());
        storage.put(key, bytes);
        String safeName = safeName(originalName, type.ext());
        String id = Ids.newId();
        try {
            jdbc.sql("""
                    INSERT INTO "FreelancerDocument" (id, "freelancerId", kind, "expiresAt", "fileKey", "fileName",
                                                      "mimeType", "sizeBytes", "uploadedById")
                    VALUES (:id, :f, :kind::"DocumentKind", :exp, :key, :name, :mime, :size, :by)
                    """).param("id", id).param("f", freelancerId).param("kind", kind).param("exp", expiresAt)
                    .param("key", key).param("name", safeName).param("mime", type.mime()).param("size", bytes.length)
                    .param("by", user.id()).update();
        } catch (RuntimeException e) {
            storage.remove(key); // pas de fichier orphelin si l'enregistrement échoue
            throw e;
        }
        events.publishEvent(new ComplianceEvents.DocumentUploaded(user.id(), id, freelancerId, kind));
        return id;
    }

    static String safeName(String name, String ext) {
        String n = name == null ? "" : Normalizer.normalize(name, Normalizer.Form.NFC)
                .replaceAll("[^\\p{L}\\p{N} ._()-]", "_");
        if (n.codePointCount(0, n.length()) > 120) n = n.substring(0, n.offsetByCodePoints(0, 120));
        return n.isEmpty() ? "document." + ext : n;
    }

    record StoredDocument(String fileName, String mimeType, byte[] bytes) {}

    /** Pièce : le freelance titulaire, l'admin, ou un manager de son périmètre ; sinon 404. */
    Optional<StoredDocument> document(String id) {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE, Role.MANAGER, Role.ADMIN);
        record D(String freelancerId, String key, String name, String mime) {}
        Optional<D> doc = jdbc.sql("""
                SELECT "freelancerId", "fileKey", "fileName", "mimeType" FROM "FreelancerDocument" WHERE id = :id
                """).param("id", id).query((rs, i) -> new D(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getString(4))).optional();
        if (doc.isEmpty() || !referential.freelancerVisible(user, doc.get().freelancerId())) return Optional.empty();
        D d = doc.get();
        if (d.key() == null || d.mime() == null || !ALLOWED_TYPES.contains(d.mime())) return Optional.empty();
        return storage.get(d.key()).map(b -> new StoredDocument(d.name(), d.mime(), b));
    }

    record MyDocument(String id, String kind, LocalDate expiresAt, String fileName, boolean hasFile) {}

    /** Pièces du freelance connecté, les plus récentes d'abord. */
    List<MyDocument> myDocuments() {
        CurrentUser user = CurrentUser.get().require(Role.FREELANCE);
        if (user.freelancerId() == null) return List.of();
        return jdbc.sql("""
                SELECT id, kind::text, "expiresAt", "fileName", "fileKey" IS NOT NULL FROM "FreelancerDocument"
                 WHERE "freelancerId" = :id ORDER BY "uploadedAt" DESC
                """).param("id", user.freelancerId())
                .query((rs, i) -> new MyDocument(rs.getString(1), rs.getString(2), rs.getObject(3, LocalDate.class),
                        rs.getString(4), rs.getBoolean(5))).list();
    }

}
