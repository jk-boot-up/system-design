package com.jkbootup.video.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

public class FsBlobStore implements BlobStore {
    private final Path root;

    public FsBlobStore(Path root) throws IOException {
        this.root = Files.createDirectories(root).toRealPath();
    }

    private Path resolve(String key) {
        Path p = root.resolve(BlobStore.safeKey(key)).normalize();
        if (!p.startsWith(root)) throw new IllegalArgumentException("bad key");
        return p;
    }

    @Override
    public long put(String key, InputStream in, long maxBytes, String contentType) throws IOException {
        Path target = resolve(key);
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName() + "." + UUID.randomUUID() + ".part");
        long total = 0;
        try (OutputStream out = Files.newOutputStream(tmp)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) throw new TooLargeException(maxBytes);
                out.write(buf, 0, n);
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);      // readers never see a half-written object
        return total;
    }

    @Override
    public void putFile(String key, Path file, String contentType) throws IOException {
        try (InputStream in = Files.newInputStream(file)) { put(key, in, Long.MAX_VALUE, contentType); }
    }

    @Override
    public Optional<Blob> get(String key) throws IOException {
        Path p = resolve(key);
        if (!Files.isRegularFile(p)) return Optional.empty();
        return Optional.of(new Blob(Files.newInputStream(p), Files.size(p), null));
    }

    @Override
    public void downloadTo(String key, Path target) throws IOException {
        Path p = resolve(key);
        if (!Files.isRegularFile(p)) throw new java.io.FileNotFoundException(key);
        Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
    }

    @Override
    public void deletePrefix(String prefix) throws IOException {
        Path p = resolve(prefix);
        if (!Files.exists(p)) return;
        try (Stream<Path> s = Files.walk(p)) {
            for (Path f : s.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(f);
        }
    }
}
