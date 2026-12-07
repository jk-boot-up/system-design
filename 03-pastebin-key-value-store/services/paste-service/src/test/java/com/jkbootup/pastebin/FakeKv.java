package com.jkbootup.pastebin;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** An in-memory key-value store that can be switched off. */
class FakeKv implements KvClient {
    final Map<String, String> data = new ConcurrentHashMap<>();
    final Map<String, Long> ttls = new ConcurrentHashMap<>();
    volatile boolean down;

    public String put(String key, String value, long ttlSeconds, String context) {
        if (down) throw new Unavailable("down", null);
        data.put(key, value);
        ttls.put(key, ttlSeconds);
        return "ctx1";
    }

    public Optional<Entry> get(String key) {
        if (down) throw new Unavailable("down", null);
        return Optional.ofNullable(data.get(key)).map(v -> new Entry(List.of(v), "ctx1"));
    }

    public void delete(String key, String context) {
        if (down) throw new Unavailable("down", null);
        data.remove(key);
    }
}
