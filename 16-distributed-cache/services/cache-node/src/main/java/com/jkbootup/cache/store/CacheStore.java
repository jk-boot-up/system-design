package com.jkbootup.cache.store;

import com.jkbootup.cache.ring.Hashing;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * The memory of one node: a map from key to bytes that never takes more than its limit. Knows nothing about networks or clusters.
 *
 * <p>Every write gets a version from one counter that never goes back, not even after a failover: a node takes over the highest
 * version that it has seen from others. With versions, copies may arrive late, twice or in another order without doing harm.
 */
public final class CacheStore {
    /** Entry object, map slot, key and array headers. Measured by StoreBench; a limit that ignores it would be broken by small values. */
    public static final int OVERHEAD_BYTES = 200;

    public record Value(byte[] bytes, long version, long remainingMillis) {
    }

    /** A value, or else a lease token; a token of 0 means that another caller is loading. */
    public record Lookup(Value value, long token) {
    }

    private final Segment[] segments;
    private final LongSupplier clock;
    private final LongSupplier wallMicros;
    private final AtomicLong lastVersion = new AtomicLong();
    private final int maxValueBytes;
    public final StoreStats stats = new StoreStats();

    /**
     * @param millis     a clock that only goes forward, for expiry
     * @param wallMicros the time of day, for versions
     */
    public CacheStore(long capacityBytes, int segmentCount, EvictionPolicy.Kind kind, LongSupplier millis, LongSupplier wallMicros) {
        if (Integer.bitCount(segmentCount) != 1) throw new IllegalArgumentException("the number of segments must be a power of two");
        this.clock = millis;
        this.wallMicros = wallMicros;
        long perSegment = capacityBytes / segmentCount;
        this.maxValueBytes = (int) Math.min(Integer.MAX_VALUE, perSegment / 2);
        segments = new Segment[segmentCount];
        for (int i = 0; i < segmentCount; i++)
            segments[i] = new Segment(kind.create(perSegment, (int) Math.min(1 << 20, perSegment / 512)), millis, stats);
    }

    public static CacheStore create(long capacityBytes, int segments, String policy) {
        return new CacheStore(capacityBytes, segments, EvictionPolicy.Kind.valueOf(policy), () -> System.nanoTime() / 1_000_000,
                () -> System.currentTimeMillis() * 1000);
    }

    public Value get(String key) {
        Segment s = segment(Hashing.hash64(key));
        synchronized (s) {
            return view(s.read(key));
        }
    }

    public long put(String key, byte[] value, long ttlMillis) {
        long hash = Hashing.hash64(key);
        Segment s = segment(hash);
        synchronized (s) {
            long version = nextVersion();           // inside the lock: the order of versions is the order of writes
            s.write(key, hash, value, ttlMillis, version, weigh(key, value));
            return version;
        }
    }

    /** A write that already has its version, from the owner of the key. */
    public boolean putCopy(String key, byte[] value, long ttlMillis, long version) {
        observe(version);
        long hash = Hashing.hash64(key);
        Segment s = segment(hash);
        synchronized (s) {
            return s.write(key, hash, value, ttlMillis, version, weigh(key, value));
        }
    }

    public record Deleted(boolean existed, long version) {
    }

    public Deleted delete(String key) {
        Segment s = segment(Hashing.hash64(key));
        synchronized (s) {
            long version = nextVersion();
            return new Deleted(s.delete(key, version), version);
        }
    }

    public boolean deleteCopy(String key, long version) {
        observe(version);
        Segment s = segment(Hashing.hash64(key));
        synchronized (s) {
            return s.delete(key, version);
        }
    }

    public Lookup getOrLease(String key, long leaseMillis) {
        Segment s = segment(Hashing.hash64(key));
        synchronized (s) {
            Value v = view(s.read(key));
            return v != null ? new Lookup(v, 0) : new Lookup(null, s.lease(key, newToken(), leaseMillis));
        }
    }

    public long lease(String key, long leaseMillis) {
        Segment s = segment(Hashing.hash64(key));
        synchronized (s) {
            return s.lease(key, newToken(), leaseMillis);
        }
    }

    /** The version of the write, or 0 when the lease is gone: expired, or ended by a delete. Then the value may be old. */
    public long putWithLease(String key, long token, byte[] value, long ttlMillis) {
        long hash = Hashing.hash64(key);
        Segment s = segment(hash);
        synchronized (s) {
            if (!s.endLease(key, token)) return 0;
            long version = nextVersion();
            s.write(key, hash, value, ttlMillis, version, weigh(key, value));
            return version;
        }
    }

    /** Without counting as a use: for moving entries to another node, which must not make them look popular. */
    public Value peek(String key) {
        Segment s = segment(Hashing.hash64(key));
        synchronized (s) {
            return view(s.peek(key));
        }
    }

    public void forget(String key) {
        Segment s = segment(Hashing.hash64(key));
        synchronized (s) {
            s.forget(key);
        }
    }

    /** The keys of one segment at this moment. Callers go segment by segment, so no lock is held for long. */
    public List<String> keysOfSegment(int i) {
        synchronized (segments[i]) {
            return segments[i].keys();
        }
    }

    public int segmentCount() {
        return segments.length;
    }

    /** Gives back the memory of expired entries. Called a few times per second. */
    public void tick() {
        for (Segment s : segments) synchronized (s) {
            s.tick();
        }
    }

    public void clear() {
        for (Segment s : segments) synchronized (s) {
            s.clear();
        }
    }

    public int size() {
        int n = 0;
        for (Segment s : segments) synchronized (s) {
            n += s.size();
        }
        return n;
    }

    public long bytes() {
        long n = 0;
        for (Segment s : segments) synchronized (s) {
            n += s.bytes();
        }
        return n;
    }

    public int maxValueBytes() {
        return maxValueBytes;
    }

    private Value view(Entry e) {
        if (e == null) return null;
        return new Value(e.value, e.version, e.expiresAt == Long.MAX_VALUE ? -1 : e.expiresAt - clock.getAsLong());
    }

    private static int weigh(String key, byte[] value) {
        return OVERHEAD_BYTES + key.length() + value.length;
    }

    private long nextVersion() {
        long now = wallMicros.getAsLong();
        return lastVersion.updateAndGet(last -> Math.max(last + 1, now));
    }

    private void observe(long version) {
        lastVersion.accumulateAndGet(version, Math::max);
    }

    /** Random, so that a token from before a restart or a failover cannot be valid by chance. */
    private static long newToken() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }

    private Segment segment(long hash) {
        return segments[(int) (hash >>> 48) & (segments.length - 1)];
    }

    List<String> allKeys() {
        List<String> all = new ArrayList<>();
        for (int i = 0; i < segments.length; i++) all.addAll(keysOfSegment(i));
        return all;
    }
}
