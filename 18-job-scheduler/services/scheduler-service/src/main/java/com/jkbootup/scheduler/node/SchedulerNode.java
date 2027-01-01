package com.jkbootup.scheduler.node;

import com.jkbootup.scheduler.SchedulerProperties;
import com.jkbootup.scheduler.store.DbClock;
import com.jkbootup.scheduler.store.FireStore;
import com.jkbootup.scheduler.store.ShardStore;
import com.jkbootup.scheduler.store.TaskStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One scheduler node: the threads and what each does. All nodes are the same; there is no leader.
 *
 * <pre>
 *   shards    every 3 s    renew leases, take or give back shards, compare clocks
 *   trigger   every 10 ms  turn the wheel, hand due jobs to the fire threads
 *   fire-n    on demand    one transaction per batch
 *   ready     every 200 ms one question for all waiting workers: is there work?
 *   reaper    every 1 s    end attempts whose lease ran out; now and then delete old history
 *   listener  always       notifications from the database
 * </pre>
 */
public final class SchedulerNode implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SchedulerNode.class);

    private final SchedulerProperties p;
    private final String id;
    private final DbClock clock;
    private final TaskStore tasks;
    private final ShardManager shards;
    private final TriggerLoop loop;
    private final ReadySignal ready;
    private final Listener listener;
    private final ExecutorService fireThreads;
    private final List<Thread> threads = new ArrayList<>();
    private final Counter reaped;
    private volatile long lastTurn = System.nanoTime();

    public SchedulerNode(SchedulerProperties p, DataSource source, DbClock clock, ShardStore shardStore, FireStore fireStore, TaskStore tasks, ReadySignal ready, MeterRegistry meters) {
        this.p = p;
        this.clock = clock;
        this.tasks = tasks;
        this.ready = ready;
        // A restarted node must not look like the one before it, or it would inherit leases without a new epoch.
        this.id = p.nodeName() + "-" + UUID.randomUUID().toString().substring(0, 6);
        clock.sync();
        this.shards = new ShardManager(shardStore, id, p.shardLease(), System::nanoTime);
        this.fireThreads = Executors.newFixedThreadPool(p.fireThreads(), Thread.ofPlatform().name("fire-", 0).factory());
        Timer lag = Timer.builder("scheduler.fire.lag").description("From the planned time to the start of the firing transaction")
                .publishPercentileHistogram().minimumExpectedValue(Duration.ofMillis(1)).maximumExpectedValue(Duration.ofMinutes(5)).register(meters);
        Counter fired = meters.counter("scheduler.fired"), skipped = meters.counter("scheduler.skipped"), lost = meters.counter("scheduler.shard.fenced");
        this.reaped = meters.counter("scheduler.lease.expired");
        this.loop = new TriggerLoop(fireStore, clock, shards::owned, id, p.tick(), p.horizon(), p.loadInterval(), p.fireBatch(), fireThreads, r -> {
            fired.increment(r.runs());
            skipped.increment(r.skipped());
            lost.increment(r.lostShards().size());
            r.lagMillis().forEach(ms -> lag.record(Math.max(0, ms), TimeUnit.MILLISECONDS));
        });
        this.listener = new Listener(() -> open(source), ready::signal, loop::jobChanged, loop::reloadAll);
        Gauge.builder("scheduler.shards.owned", () -> shards.owned().size()).register(meters);
        Gauge.builder("scheduler.wheel.timers", () -> loop.view().timers()).register(meters);
        Gauge.builder("scheduler.clock.skew.ms", clock::wallSkewMillis).register(meters);
        Gauge.builder("scheduler.clock.error.ms", clock::errorMillis).register(meters);
        Gauge.builder("scheduler.claims.waiting", ready::waiting).register(meters);
    }

    private static java.sql.Connection open(DataSource source) throws SQLException {
        // Not from the pool: this connection is kept for as long as the node lives.
        if (source.isWrapperFor(com.zaxxer.hikari.HikariDataSource.class)) {
            var h = source.unwrap(com.zaxxer.hikari.HikariDataSource.class);
            return java.sql.DriverManager.getConnection(h.getJdbcUrl(), h.getUsername(), h.getPassword());
        }
        return source.getConnection();
    }

    public void start() {
        every("shards", p.shardRenew(), () -> { shards.round(); clock.sync(); });
        every("trigger", p.tick(), () -> { loop.turn(); lastTurn = System.nanoTime(); });
        every("ready", p.readyProbe(), () -> { if (ready.waiting() > 0 && tasks.anyReady()) ready.signal(); });
        every("reaper", p.reapInterval(), () -> {
            int n = tasks.reap(500);
            if (n > 0) { reaped.increment(n); log.info("{} leases ran out", n); }
            tasks.deleteFinishedBefore(p.keepHistory(), 500);
        });
        Thread l = Thread.ofPlatform().name("listener").start(listener);
        threads.add(l);
        log.info("node {} started; this computer's clock is {} ms away from the database, which does not matter", id, clock.wallSkewMillis());
    }

    private void every(String name, Duration pause, Runnable work) {
        threads.add(Thread.ofPlatform().name(name).start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try { work.run(); } catch (RuntimeException e) { log.warn("{} failed, trying again: {}", name, e.toString()); }
                try { Thread.sleep(pause); } catch (InterruptedException stop) { return; }
            }
        }));
    }

    public String id() { return id; }
    public Map<Integer, Long> ownedShards() { return shards.owned(); }
    public int liveNodes() { return shards.liveNodes(); }
    public TriggerLoop.View wheel() { return loop.view(); }
    public DbClock clock() { return clock; }
    /** False when the trigger thread has not come round for ten seconds. Then a restart is the right answer. */
    public boolean turning() { return System.nanoTime() - lastTurn < Duration.ofSeconds(10).toNanos(); }

    /** For tests: stop everything as a crash would, without giving the leases back. */
    public void crash() {
        threads.forEach(Thread::interrupt);
        for (Thread t : threads) try { t.join(3000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        fireThreads.shutdownNow();
    }

    /** A planned stop hands the shards over at once, so the others need not wait for the leases to run out. */
    @Override public void close() {
        threads.forEach(Thread::interrupt);
        for (Thread t : threads) try { t.join(3000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        fireThreads.shutdown();
        try { fireThreads.awaitTermination(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        try { shards.leave(); } catch (RuntimeException e) { log.warn("could not give the shards back, their leases will run out: {}", e.toString()); }
        log.info("node {} stopped", id);
    }
}
