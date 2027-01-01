package com.jkbootup.cache.client;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.DoubleSupplier;

/**
 * Cache-aside for an application: "give me this key, and here is how to load it". Everything that goes wrong in practice when many
 * callers miss at once is handled here, so that the application cannot forget it.
 */
public final class LoadingCache {
    public interface Loader {
        /** The value, or null when it does not exist. */
        byte[] load(String key);
    }

    /** Where the answer came from. */
    public enum Source { NEAR, HIT, LOADED, WAITED, SHARED, DIRECT }

    /** @param value null when the thing does not exist */
    public record Result(byte[] value, Source source) {
    }

    /** The database already has as many loads as it can take. Better to refuse some callers than to lose the database for all. */
    public static final class LoadRejectedException extends RuntimeException {
        public LoadRejectedException() {
            super("too many loads at the same time", null, false, false);
        }
    }

    public record Settings(Duration ttl, Duration absentTtl, double ttlJitter, double beta, Duration waitForOther, int maxConcurrentLoads,
                           Duration loadQueueTime, int nearEntries, Duration nearTtl) {
        public static Settings defaults() {
            return new Settings(Duration.ofMinutes(10), Duration.ofSeconds(30), 0.1, 1.0, Duration.ofSeconds(3), 16, Duration.ofMillis(500),
                    1000, Duration.ofSeconds(1));
        }
    }

    public static final class Counters {
        public final LongAdder near = new LongAdder(), hits = new LongAdder(), loads = new LongAdder(), waited = new LongAdder(),
                shared = new LongAdder(), direct = new LongAdder(), earlyRefreshes = new LongAdder(), refusedStores = new LongAdder(),
                rejectedLoads = new LongAdder();
    }

    private final CacheClient client;
    private final Settings settings;
    private final SingleFlight<String, Result> flights = new SingleFlight<>();
    private final NearCache<Result> near;
    private final Semaphore loadSlots;
    private final DoubleSupplier random;
    public final Counters counters = new Counters();

    public LoadingCache(CacheClient client, Settings settings) {
        this(client, settings, () -> ThreadLocalRandom.current().nextDouble());
    }

    public LoadingCache(CacheClient client, Settings settings, DoubleSupplier random) {
        this.client = client;
        this.settings = settings;
        this.random = random;
        this.near = new NearCache<>(settings.nearEntries(), settings.nearTtl().toMillis(), () -> System.nanoTime() / 1_000_000);
        this.loadSlots = new Semaphore(settings.maxConcurrentLoads());
    }

    public Result get(String key, Loader loader, Protection protection) {
        if (protection.nearCache()) {
            Result n = near.get(key);
            if (n != null) {
                counters.near.increment();
                return new Result(n.value(), Source.NEAR);
            }
        }
        if (!protection.singleFlight()) return fetch(key, loader, protection);
        var outcome = flights.run(key, () -> fetch(key, loader, protection));
        if (!outcome.shared()) return outcome.value();
        counters.shared.increment();
        return new Result(outcome.value().value(), Source.SHARED);
    }

    private Result fetch(String key, Loader loader, Protection protection) {
        try {
            return protection.lease() ? fetchWithLease(key, loader, protection) : fetchPlain(key, loader);
        } catch (CacheUnavailableException e) {
            counters.direct.increment();             // the cache is a help, not a condition: answer from the database, within its limits
            return new Result(load(key, loader).payload(), Source.DIRECT);
        }
    }

    /** What most code does: look, load, store. Two things are wrong with it, see {@link #fetchWithLease}. */
    private Result fetchPlain(String key, Loader loader) {
        CacheClient.Value v = client.get(key);
        Envelope cached = v == null ? null : Envelope.decode(v.bytes());
        if (cached != null) {
            counters.hits.increment();
            return new Result(cached.payload(), Source.HIT);
        }
        Envelope loaded = load(key, loader);
        client.set(key, loaded.encode(), ttlFor(loaded));
        return new Result(loaded.payload(), Source.LOADED);
    }

    /**
     * The node gives one caller in the whole fleet the right to load, so a missing hot key costs one query, not one per process. The
     * same token closes the race in which a slow reader stores a value that a writer has just replaced and deleted.
     */
    private Result fetchWithLease(String key, Loader loader, Protection protection) {
        long deadline = System.nanoTime() + settings.waitForOther().toNanos();
        for (long pause = 5; ; pause = Math.min(pause * 2, 80)) {
            CacheClient.Lookup look = client.getOrLease(key);
            Envelope cached = look.hit() ? Envelope.decode(look.value().bytes()) : null;
            if (cached != null) {
                counters.hits.increment();
                Result r = new Result(cached.payload(), pause == 5 ? Source.HIT : Source.WAITED);
                if (protection.nearCache() && look.value().hot()) near.put(key, r);
                if (protection.earlyRefresh() && EarlyRefresh.shouldRefresh(look.value().remainingMillis(), cached.loadMillis(), settings.beta(),
                        1.0 - random.getAsDouble())) refreshInBackground(key, loader);
                return r;
            }
            if (look.mayLoad()) return loadAndStore(key, look.leaseToken(), loader);
            if (look.hit() && !look.fromReplica()) {           // written in a format we cannot read: replace it
                long token = client.lease(key);
                if (token > 0) return loadAndStore(key, token, loader);
            }
            // The copy has nothing, or nothing readable, and the owner is down: there is no lease to wait for.
            if (look.fromReplica()) return new Result(load(key, loader).payload(), Source.DIRECT);
            if (System.nanoTime() > deadline) return new Result(load(key, loader).payload(), Source.DIRECT);
            if (pause == 5) counters.waited.increment();
            sleep(pause + ThreadLocalRandom.current().nextLong(pause));      // spread out, or all waiters would come back together
        }
    }

    private Result loadAndStore(String key, long token, Loader loader) {
        Envelope loaded = load(key, loader);
        try {
            if (!client.setWithLease(key, token, loaded.encode(), ttlFor(loaded))) counters.refusedStores.increment();
        } catch (CacheUnavailableException e) {
            counters.refusedStores.increment();      // we have the value; that it is not stored costs one more miss
        }
        return new Result(loaded.payload(), Source.LOADED);
    }

    private void refreshInBackground(String key, Loader loader) {
        Thread.ofVirtual().name("early-refresh").start(() -> {
            try {
                long token = client.lease(key);
                if (token == 0) return;              // somebody else is already on it
                counters.earlyRefreshes.increment();
                loadAndStore(key, token, loader);
            } catch (RuntimeException e) {
                // the old value is still valid; the next reader tries again
            }
        });
    }

    private Envelope load(String key, Loader loader) {
        boolean slot = false;
        try {
            slot = loadSlots.tryAcquire(settings.loadQueueTime().toMillis(), TimeUnit.MILLISECONDS);
            if (!slot) {
                counters.rejectedLoads.increment();
                throw new LoadRejectedException();
            }
            long start = System.nanoTime();
            counters.loads.increment();
            byte[] value = loader.load(key);
            return new Envelope(value == null, (int) Math.max(1, (System.nanoTime() - start) / 1_000_000), value);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LoadRejectedException();
        } finally {
            if (slot) loadSlots.release();
        }
    }

    /** Values that were loaded together must not expire together, so every life is up to ten percent shorter or longer. */
    private Duration ttlFor(Envelope e) {
        long base = (e.absent() ? settings.absentTtl() : settings.ttl()).toMillis();
        return Duration.ofMillis(Math.max(1, Math.round(base * (1 + settings.ttlJitter() * (2 * random.getAsDouble() - 1)))));
    }

    /** Call after the database has committed the change. Throws when the cluster could not confirm; keep the key and try again. */
    public void invalidate(String key) {
        near.remove(key);
        flights.forget(key);                         // whoever asks from now on must not join a load that began before the change
        client.delete(key);
        near.remove(key);                            // a reader may have put it back between the two lines above
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CacheUnavailableException("interrupted", e);
        }
    }
}
