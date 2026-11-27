package com.freelancehub.platform;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Stockage privé des fichiers (signatures, pièces justificatives), ADR-0007. Même répertoire et mêmes clés
 * que l'ancienne implémentation Next.js ({@code src/lib/storage.ts}, {@code storage-keys.ts}) : les fichiers déjà
 * déposés sont lus tels quels.
 * Aucun nom fourni par l'utilisateur n'entre dans un chemin (invariant 9).
 */
public interface FileStorage {

    Pattern KEY = Pattern.compile("^(signatures|documents)/[0-9a-f-]{36}\\.(png|pdf|jpg)$");

    static boolean isKey(String key) {
        return key != null && KEY.matcher(key).matches();
    }

    /** {@code prefix} : "signatures" ou "documents" ; {@code ext} : "png", "pdf" ou "jpg". */
    static String newKey(String prefix, String ext) {
        String key = prefix + "/" + UUID.randomUUID() + "." + ext;
        if (!isKey(key)) throw new IllegalArgumentException("Clé de stockage invalide");
        return key;
    }

    /** Écrit un nouveau fichier ; refuse d'écraser un fichier existant. */
    void put(String key, byte[] data);

    Optional<byte[]> get(String key);

    void remove(String key);

    /**
     * Entrées d'un dossier fixe du stockage ({@code "signatures"} ou {@code "documents"}), avec leur date de
     * modification, sans contrôle du nom (recherche des fichiers orphelins par la rétention, comme {@code readdir}) :
     * {@link #remove} refuse ensuite toute clé hors format. Dossier absent : liste vide.
     */
    List<Entry> list(String folder);

    /** {@code key} : dossier/nom, pas forcément une clé valide. */
    record Entry(String key, Instant modified) {}
}
