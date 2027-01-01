package com.jkbootup.scheduler.node;

import com.jkbootup.scheduler.core.HierarchicalTimingWheel;
import com.jkbootup.scheduler.core.HierarchicalTimingWheel.Timer;
import com.jkbootup.scheduler.core.TimeSource;
import com.jkbootup.scheduler.store.FireStore;
import com.jkbootup.scheduler.store.FireStore.Upcoming;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One thread that owns the timing wheel. It loads the jobs of the coming minute, waits for them in memory, and hands due ones in batches to the fire
 * threads. The wheel holds copies only: if anything goes wrong the timers are thrown away and read again from the database.
 *
 * <p>All fields without a comment are touched by the loop thread only. Other threads talk to it through {@link #commands}.
 */
public final class TriggerLoop {
    private static final Logger log = LoggerFactory.getLogger(TriggerLoop.class);
    private static final int LOAD_LIMIT = 20_000;
    /** A job that is this late in the database and has no timer here was missed by the regular load: take it now. */
    private static final Duration FORGOTTEN = Duration.ofSeconds(2);

    public record View(int timers, int[] levels, long[] occupied, int[] hands, int firing) {}

    private final FireStore store;
    private final TimeSource time;
    private final Supplier<Map<Integer, Long>> owned;
    private final String node;
    private final Duration horizon, loadInterval;
    private final int batch;
    private final Executor fireThreads;
    private final Consumer<FireStore.Result> onFired;
    private final ConcurrentLinkedQueue<Runnable> commands = new ConcurrentLinkedQueue<>();

    private final HierarchicalTimingWheel<Upcoming> wheel;
    private final Map<UUID, Timer<Upcoming>> timers = new HashMap<>();
    private final Set<UUID> firing = new HashSet<>();
    private Set<Integer> loadedShards = Set.of();
    private Instant loadedUntil = Instant.EPOCH;
    private long nextLoad = Long.MIN_VALUE;
    private volatile View view = new View(0, new int[0], new long[0], new int[0], 0);

    public TriggerLoop(FireStore store, TimeSource time, Supplier<Map<Integer, Long>> owned, String node, Duration tick, Duration horizon, Duration loadInterval,
                       int batch, Executor fireThreads, Consumer<FireStore.Result> onFired) {
        this.store = store; this.time = time; this.owned = owned; this.node = node; this.horizon = horizon; this.loadInterval = loadInterval;
        this.batch = batch; this.fireThreads = fireThreads; this.onFired = onFired;
        this.wheel = new HierarchicalTimingWheel<>(tick.toMillis(), 4, time.millis());
    }

    /** One turn: commands, load if it is time, then everything that is due. Called about once per tick. */
    public void turn() {
        for (Runnable c; (c = commands.poll()) != null; ) c.run();
        long now = time.millis();
        Map<Integer, Long> shards = owned.get();
        if (!shards.keySet().equals(loadedShards) || now >= nextLoad) load(shards, now);
        List<Upcoming> due = new ArrayList<>();
        wheel.advanceTo(now, u -> { timers.remove(u.jobId()); firing.add(u.jobId()); due.add(u); });
        for (int i = 0; i < due.size(); i += batch) fire(shards, due.subList(i, Math.min(due.size(), i + batch)));
        view = new View(wheel.size(), wheel.levelSizes(), wheel.occupiedSlots(), wheel.hands(), firing.size());
    }

    private void load(Map<Integer, Long> shards, long nowMillis) {
        Instant now = Instant.ofEpochMilli(nowMillis), to = now.plus(horizon);
        nextLoad = nowMillis + loadInterval.toMillis();
        if (!shards.keySet().equals(loadedShards)) {                  // another set of shards: forget everything and read it all
            timers.values().forEach(wheel::cancel);
            timers.clear();
            loadedUntil = Instant.EPOCH;
            loadedShards = Set.copyOf(shards.keySet());
        }
        if (shards.isEmpty()) return;
        boolean fresh = loadedUntil.equals(Instant.EPOCH);
        // A steady node reads only the new slice of time at the far end, plus anything that was overlooked.
        List<Upcoming> found = store.upcoming(shards.keySet(), loadedUntil, to, LOAD_LIMIT);
        found.forEach(this::set);
        if (!fresh) store.upcoming(shards.keySet(), Instant.EPOCH, now.minus(FORGOTTEN), LOAD_LIMIT).forEach(u -> { if (!timers.containsKey(u.jobId())) set(u); });
        // A full page means there is more: go on from its last time at the next turn.
        if (found.size() == LOAD_LIMIT) { loadedUntil = found.getLast().fireAt().minusMillis(1); nextLoad = nowMillis; }
        else loadedUntil = to;
    }

    private void set(Upcoming u) {
        if (firing.contains(u.jobId())) return;                       // its result will say when to look again
        Timer<Upcoming> old = timers.get(u.jobId());
        if (old != null) {
            if (old.value().fireAt().equals(u.fireAt())) return;
            wheel.cancel(old);
        }
        timers.put(u.jobId(), wheel.schedule(u.fireAt().toEpochMilli(), u));
    }

    private void fire(Map<Integer, Long> shards, List<Upcoming> due) {
        Map<UUID, Integer> shardOf = new HashMap<>();
        due.forEach(u -> shardOf.put(u.jobId(), u.shard()));
        fireThreads.execute(() -> {
            try {
                FireStore.Result r = store.fire(node, shards, shardOf.keySet());
                onFired.accept(r);
                commands.add(() -> done(shardOf, r));
            } catch (RuntimeException e) {
                // Nothing was written. Drop the timers; the look for overlooked jobs brings them back within one load interval.
                log.warn("firing {} jobs failed, they will be loaded again: {}", shardOf.size(), e.toString());
                commands.add(() -> firing.removeAll(shardOf.keySet()));
            }
        });
    }

    private void done(Map<UUID, Integer> shardOf, FireStore.Result r) {
        firing.removeAll(shardOf.keySet());
        r.next().forEach((id, at) -> {
            int shard = shardOf.get(id);
            if (loadedShards.contains(shard) && !r.lostShards().contains(shard) && at.isPresent() && !at.get().isAfter(loadedUntil)) set(new Upcoming(id, shard, at.get()));
        });
    }

    /** A job was created or changed. Reads that one row on the calling thread, then lets the loop set the timer. */
    public void jobChanged(UUID id) {
        store.upcoming(id).ifPresentOrElse(
                u -> commands.add(() -> { if (loadedShards.contains(u.shard()) && !u.fireAt().isAfter(loadedUntil)) set(u); }),
                () -> commands.add(() -> { Timer<Upcoming> t = timers.remove(id); if (t != null) wheel.cancel(t); }));
    }

    /** Hints may have been lost: read everything again. */
    public void reloadAll() { commands.add(() -> { loadedShards = Set.of(); nextLoad = Long.MIN_VALUE; }); }

    public View view() { return view; }
}
