package com.jkbootup.sync.storage;

import java.io.IOException;
import java.util.Optional;

/** Where chunk bytes live, keyed by the SHA-256 of the bytes (64 lowercase hex characters). Chunks are immutable: putting the same hash twice is harmless. */
public interface ChunkStore {
    void put(String hash, byte[] bytes) throws IOException;

    Optional<byte[]> get(String hash) throws IOException;

    void delete(String hash) throws IOException;

    static String check(String hash) {
        if (hash == null || !hash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("bad chunk hash");
        return hash;
    }

    /** Spreads keys over directories/prefixes: ab/cd/abcd…. */
    static String key(String hash) { return "chunks/" + check(hash).substring(0, 2) + "/" + hash; }
}
