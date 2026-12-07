package com.jkbootup.video.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Optional;

/** Where bytes live. Keys look like "src/<id>" and "hls/<id>/720p/seg_00001.ts". Implementations: a directory (dev, tests) and S3-compatible object storage. */
public interface BlobStore {
    /** Streams the input to the key. @return bytes stored; throws {@link TooLargeException} (and stores nothing) if the input exceeds maxBytes */
    long put(String key, InputStream in, long maxBytes, String contentType) throws IOException;

    void putFile(String key, Path file, String contentType) throws IOException;

    Optional<Blob> get(String key) throws IOException;

    void downloadTo(String key, Path target) throws IOException;

    void deletePrefix(String prefix) throws IOException;

    record Blob(InputStream stream, long length, String contentType) {}

    class TooLargeException extends IOException {
        public TooLargeException(long max) { super("larger than " + max + " bytes"); }
    }

    /** Keys are built from validated ids and fixed names, but anything coming from a URL goes through here. */
    static String safeKey(String key) {
        if (key.isEmpty() || key.startsWith("/") || key.contains("\\") || key.contains("\0")) throw new IllegalArgumentException("bad key");
        for (String part : key.split("/", -1)) if (part.isEmpty() || part.equals(".") || part.equals("..")) throw new IllegalArgumentException("bad key");
        return key;
    }
}
