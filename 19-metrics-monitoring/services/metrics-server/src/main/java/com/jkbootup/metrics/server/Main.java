package com.jkbootup.metrics.server;

import com.jkbootup.metrics.query.Engine;
import com.jkbootup.metrics.rules.AlertSender;
import com.jkbootup.metrics.rules.RuleEngine;
import com.jkbootup.metrics.scrape.Scraper;
import com.jkbootup.metrics.storage.Head;
import com.jkbootup.metrics.storage.Tsdb;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Puts the parts together and owns the timers. */
public final class Main implements AutoCloseable {
    private final Tsdb db;
    private final Scraper scraper;
    private final HttpApi api;
    private final ScheduledExecutorService timers = Executors.newScheduledThreadPool(3, r -> Thread.ofPlatform().daemon().name("timer").unstarted(r));
    private volatile boolean ready;

    public Main(Config c, Path data, int port, String token, Clock clock) throws IOException {
        SelfMetrics metrics = new SelfMetrics();
        long start = System.nanoTime();
        db = new Tsdb(data, c.store(), clock);
        Log.info("store_open", "records", db.replay().records(), "dropped_bytes", db.replay().droppedBytes(), "log", db.replay().note(),
                "series", db.head().seriesCount(), "blocks", db.blocks().size(), "ms", (System.nanoTime() - start) / 1_000_000);
        // A sample of a running query takes 16 bytes. One query may fill a quarter of the heap and no more, or it could end the process.
        long maxSamples = Math.min(20_000_000, Runtime.getRuntime().maxMemory() / 64);
        Engine engine = new Engine(db, maxSamples, 20_000);
        scraper = new Scraper(db, clock, ms -> metrics.observeMs("scrape_seconds", ms));
        RuleEngine rules = new RuleEngine(db, engine, c.recordings(), c.alerts());
        rules.restore(clock.millis());
        AlertSender sender = new AlertSender(c.routers(), c.resendMs(), c.externalLabels());
        gauges(metrics, start);
        api = new HttpApi(port, db, engine, scraper, rules, metrics, clock, token, () -> ready).start();
        scraper.apply(c.scrape());

        every(c.syncMs(), "sync", metrics, db::sync);
        every(Math.max(1000, c.store().block().toMillis() / 20), "maintenance", metrics, () -> {
            long t = System.nanoTime();
            db.maintain();
            metrics.observeMs("maintenance_seconds", (System.nanoTime() - t) / 1e6);
        });
        every(c.ruleIntervalMs(), "rules", metrics, () -> {
            long now = clock.millis(), t = System.nanoTime();
            rules.evaluate(now);
            if (sender.send(rules.alerts(), now) > 0) metrics.count("alert_router_failures_total");
            metrics.observeMs("rule_round_seconds", (System.nanoTime() - t) / 1e6);
        });
        ready = true;
        Log.info("started", "port", api.port(), "targets", scraper.targets().size(), "alert_rules", c.alerts().size());
    }

    private interface Task {
        void run() throws Exception;
    }

    /** A task that throws is logged and runs again next time. The plain executor would silently never run it again. */
    private void every(long ms, String name, SelfMetrics metrics, Task task) {
        timers.scheduleWithFixedDelay(() -> {
            try {
                task.run();
            } catch (Exception | StackOverflowError e) {
                metrics.count("background_failures_total{task=\"" + name + "\"}");
                Log.error("background_task_failed", "task", name, "error", e);
            }
        }, ms, ms, TimeUnit.MILLISECONDS);
    }

    private void gauges(SelfMetrics m, long start) {
        Head h = db.head();
        m.gauge("store_head_series", h::seriesCount);
        m.gauge("store_head_chunk_bytes", h::chunkBytes);
        m.gauge("store_samples_appended_total", h::storedCount);
        for (Head.Outcome o : Head.Outcome.values())
            if (o != Head.Outcome.STORED) m.gauge("store_samples_refused_total{reason=\"" + o.name().toLowerCase(java.util.Locale.ROOT) + "\"}", () -> h.refusedCount(o));
        m.gauge("store_blocks", () -> db.blocks().size());
        m.gauge("store_block_bytes", () -> db.blocks().stream().mapToLong(com.jkbootup.metrics.storage.Block::bytes).sum());
        m.gauge("store_compactions_total", db::compactions);
        m.gauge("store_wal_bytes", () -> {
            try {
                return db.walBytes();
            } catch (IOException e) {
                return Double.NaN;
            }
        });
        m.gauge("process_uptime_seconds", () -> (System.nanoTime() - start) / 1e9);
        m.gauge("jvm_heap_used_bytes", () -> Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
        m.gauge("jvm_heap_max_bytes", () -> Runtime.getRuntime().maxMemory());
    }

    public int port() {
        return api.port();
    }

    /** Stops taking traffic first, then the sources of samples, then the store. */
    @Override
    public void close() throws IOException {
        ready = false;
        api.close();
        scraper.close();
        timers.shutdown();
        try {
            timers.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        db.close();
        Log.info("stopped");
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> env = System.getenv();
        Config c = Config.read(Path.of(env.getOrDefault("CONFIG", "/etc/metrics/config.yaml")), env);
        Main m = new Main(c, Path.of(env.getOrDefault("DATA_DIR", "/data")), Integer.parseInt(env.getOrDefault("PORT", "8080")), env.get("API_TOKEN"), Clock.systemUTC());
        Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().unstarted(() -> {
            try {
                m.close();
            } catch (Exception e) {
                Log.error("stop_failed", "error", e);
            }
        }));
        Thread.currentThread().join();
    }
}
