package com.jkbootup.cache.store;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * One slice of the store with its own lock, map, eviction policy, timers and leases. Even a read changes the order of the eviction
 * list, so a read needs the lock too; slicing the store is what lets many cores work at the same time.
 *
 * <p>Not thread-safe by itself: {@link CacheStore} holds the monitor of the segment around every call.
 */
final class Segment {
    /** How long a delete is remembered. It must outlive the slowest copy of an older value that is still on its way between nodes. */
    static final long TOMBSTONE_MILLIS = 30_000;
    private static final int MAX_TOMBSTONES = 20_000;

    private record Lease(long token, long until) {
    }

    private record Tombstone(long version, long until) {
    }

    private final HashMap<String, Entry> map = new HashMap<>();
    private final HashMap<String, Lease> leases = new HashMap<>();
    private final HashMap<String, Tombstone> tombstones = new HashMap<>();
    private final EvictionPolicy policy;
    private final TimerWheel timers;
    private final LongSupplier clock;
    private final StoreStats stats;
    private long bytes;

    Segment(EvictionPolicy policy, LongSupplier clock, StoreStats stats) {
        this.policy = policy;
        this.clock = clock;
        this.stats = stats;
        this.timers = new TimerWheel(clock.getAsLong());
    }

    /** The live entry, counted as a use. */
    Entry read(String key) {
        Entry e = live(key);
        if (e == null) {
            stats.misses.increment();
            return null;
        }
        stats.hits.increment();
        policy.hit(e);
        return e;
    }

    private Entry live(String key) {
        Entry e = map.get(key);
        if (e == null || e.expiresAt > clock.getAsLong()) return e;
        drop(e);
        stats.expirations.increment();
        return null;
    }

    /** False when we already know something newer about this key: a newer value, or a newer delete. */
    boolean write(String key, long hash, byte[] value, long ttlMillis, long version, int weight) {
        long now = clock.getAsLong();
        Tombstone t = tombstones.get(key);
        if (t != null && t.version >= version) {
            stats.staleWrites.increment();
            return false;
        }
        Entry e = live(key);
        if (e != null && e.version >= version) {
            stats.staleWrites.increment();
            return false;
        }
        boolean isNew = e == null;
        if (isNew) {
            e = new Entry(key, hash);
            e.weight = weight;
            map.put(key, e);
            bytes += weight;
        } else {
            bytes += weight - e.weight;
            policy.reweighed(e, weight);
        }
        e.value = value;
        e.version = version;
        e.expiresAt = ttlMillis <= 0 ? Long.MAX_VALUE : now + ttlMillis;
        timers.schedule(e);
        if (isNew) policy.added(e);
        else policy.hit(e);
        for (Entry victim; (victim = policy.victim()) != null; ) {
            drop(victim);
            stats.evictions.increment();
        }
        return true;
    }

    /** Removes the value, ends a lease that is out for it, and remembers the delete so that an older value cannot come back. */
    boolean delete(String key, long version) {
        leases.remove(key);
        Entry e = live(key);
        if (e != null && e.version > version) return false;
        if (tombstones.size() < MAX_TOMBSTONES || tombstones.containsKey(key))
            tombstones.merge(key, new Tombstone(version, clock.getAsLong() + TOMBSTONE_MILLIS), (a, b) -> a.version > b.version ? a : b);
        if (e == null) return false;
        drop(e);
        return true;
    }

    /** The right to load this key: the token, or 0 when another caller holds the right. */
    long lease(String key, long token, long leaseMillis) {
        long now = clock.getAsLong();
        Lease l = leases.get(key);
        if (l != null && l.until > now) {
            stats.leaseWaits.increment();
            return 0;
        }
        leases.put(key, new Lease(token, now + leaseMillis));
        stats.leasesGranted.increment();
        return token;
    }

    boolean endLease(String key, long token) {
        Lease l = leases.get(key);
        if (l == null || l.token != token || l.until <= clock.getAsLong()) {
            stats.leaseRefusals.increment();
            return false;
        }
        leases.remove(key);
        return true;
    }

    void tick() {
        long now = clock.getAsLong();
        timers.advance(now, e -> {
            drop(e);
            stats.expirations.increment();
        });
        leases.values().removeIf(l -> l.until <= now);
        tombstones.values().removeIf(t -> t.until <= now);
    }

    /** Forgets the entry without a trace: eviction, expiry, or because another node owns the key now. */
    private void drop(Entry e) {
        map.remove(e.key);
        policy.removed(e);
        timers.cancel(e);
        bytes -= e.weight;
    }

    void forget(String key) {
        Entry e = map.get(key);
        if (e != null) drop(e);
    }

    void clear() {
        for (String key : keys()) forget(key);
        leases.clear();
        tombstones.clear();
    }

    Entry peek(String key) {
        return live(key);
    }

    List<String> keys() {
        return new ArrayList<>(map.keySet());
    }

    int size() {
        return map.size();
    }

    long bytes() {
        return bytes;
    }
}
