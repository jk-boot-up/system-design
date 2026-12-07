package com.jkbootup.pastebin;

import java.util.List;
import java.util.Optional;

/** The paste service's view of the key-value store. */
public interface KvClient {
    record Entry(List<String> versions, String context) {}

    class Unavailable extends RuntimeException {
        public Unavailable(String message, Throwable cause) { super(message, cause); }
    }

    /** @return the context of the write */
    String put(String key, String value, long ttlSeconds, String context);

    /** @return empty when the key does not exist (or was deleted) */
    Optional<Entry> get(String key);

    void delete(String key, String context);
}
