package com.freelancehub.platform.internal;

import com.freelancehub.platform.FileStorage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Implémentation locale (dossier hors de toute ressource web), comme Next.js. Fichiers en 0600, dossiers en 0700.
 * Une seule instance tant que le stockage objet n'est pas choisi (Q-23).
 */
@Component
class LocalFileStorage implements FileStorage {

    /** Seuls dossiers du stockage (préfixes des clés). */
    private static final Set<String> FOLDERS = Set.of("signatures", "documents");

    private final Path root;

    LocalFileStorage(@Value("${freelancehub.storage.dir:storage}") String dir) {
        this.root = Path.of(dir).toAbsolutePath().normalize();
    }

    private Path resolve(String key) {
        if (!FileStorage.isKey(key)) throw new IllegalArgumentException("Clé de stockage invalide");
        Path full = root.resolve(key).normalize();
        if (!full.startsWith(root)) throw new IllegalArgumentException("Clé de stockage invalide");
        return full;
    }

    @Override
    public void put(String key, byte[] data) {
        Path full = resolve(key);
        try {
            if (!Files.exists(full.getParent())) {
                Files.createDirectories(full.getParent(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            }
            Files.write(full, data, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            Files.setPosixFilePermissions(full, PosixFilePermissions.fromString("rw-------"));
        } catch (FileAlreadyExistsException e) {
            throw new IllegalStateException("Fichier déjà présent", e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public Optional<byte[]> get(String key) {
        try {
            return Optional.of(Files.readAllBytes(resolve(key)));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void remove(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public List<Entry> list(String folder) {
        if (!FOLDERS.contains(folder)) throw new IllegalArgumentException("Dossier de stockage invalide");
        Path dir = root.resolve(folder);
        if (!Files.isDirectory(dir)) return List.of();
        List<Entry> entries = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                entries.add(new Entry(folder + "/" + p.getFileName(), Files.getLastModifiedTime(p).toInstant()));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return entries;
    }
}
