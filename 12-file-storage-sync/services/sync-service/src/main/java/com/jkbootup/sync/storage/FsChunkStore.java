package com.jkbootup.sync.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

/** A directory: development and tests. Writes go to a temp file and are moved into place, so a reader never sees half a chunk. */
public class FsChunkStore implements ChunkStore {
    private final Path root;

    public FsChunkStore(Path root) throws IOException {
        this.root = root.toAbsolutePath().normalize();
        Files.createDirectories(this.root);
    }

    private Path path(String hash) { return root.resolve(ChunkStore.key(hash)); }

    @Override
    public void put(String hash, byte[] bytes) throws IOException {
        Path target = path(hash);
        Files.createDirectories(target.getParent());
        Path tmp = Files.createTempFile(target.getParent(), "up", ".part");
        try {
            Files.write(tmp, bytes);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @Override
    public Optional<byte[]> get(String hash) throws IOException {
        Path p = path(hash);
        return Files.exists(p) ? Optional.of(Files.readAllBytes(p)) : Optional.empty();
    }

    @Override
    public void delete(String hash) throws IOException { Files.deleteIfExists(path(hash)); }
}
