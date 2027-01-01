package com.jkbootup.judge.runner.agent;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Test data by content hash, least recently used out first, bounded in bytes. A hash never changes its meaning, so nothing here is ever stale:
 * a corrected test case is a new hash.
 */
final class BlobCache {
    interface Source { byte[] fetch(String sha256) throws IOException, InterruptedException; }

    private final long maxBytes;
    private final Source source;
    private final Map<String, byte[]> kept = new LinkedHashMap<>(16, 0.75f, true);
    private long bytes;
    long hits, misses;

    BlobCache(long maxBytes, Source source) {
        this.maxBytes = maxBytes;
        this.source = source;
    }

    synchronized byte[] get(String sha256) throws IOException, InterruptedException {
        byte[] b = kept.get(sha256);
        if (b != null) {
            hits++;
            return b;
        }
        misses++;
        b = source.fetch(sha256);
        if (!sha256(b).equals(sha256)) throw new IOException("test data " + sha256 + " arrived damaged");
        if (b.length <= maxBytes) {
            kept.put(sha256, b);
            bytes += b.length;
            var oldest = kept.entrySet().iterator();
            while (bytes > maxBytes) {
                bytes -= oldest.next().getValue().length;
                oldest.remove();
            }
        }
        return b;
    }

    synchronized long bytes() { return bytes; }

    static String sha256(byte[] b) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(b));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
