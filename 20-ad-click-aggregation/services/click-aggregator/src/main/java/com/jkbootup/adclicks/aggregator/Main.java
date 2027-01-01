package com.jkbootup.adclicks.aggregator;

import com.jkbootup.adclicks.aggregator.replay.ReplayCommand;
import com.jkbootup.adclicks.aggregator.store.CheckpointStore;
import com.jkbootup.adclicks.aggregator.stream.Topics;
import com.jkbootup.adclicks.aggregator.stream.Worker;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.binder.jvm.JvmGcMetrics;
import io.micrometer.core.instrument.binder.jvm.JvmMemoryMetrics;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** {@code stream} (the default) counts live clicks; {@code replay --from … --to …} counts a closed range again. One image, one set of rules. */
public final class Main {
    private static final Logger log = LoggerFactory.getLogger(Main.class);

    private Main() {}

    public static void main(String[] args) throws Exception {
        Settings s = Settings.from(System.getenv());
        if (args.length > 0 && args[0].equals("replay")) {
            try (HikariDataSource db = database(s)) {
                System.exit(ReplayCommand.run(s, db, Arrays.copyOfRange(args, 1, args.length)));
            }
        }
        stream(s);
    }

    private static void stream(Settings s) throws Exception {
        HikariDataSource db = database(s);
        Flyway.configure().dataSource(db).load().migrate();
        Topics.ensure(s, Short.parseShort(System.getenv().getOrDefault("TOPIC_REPLICAS", "1")));

        PrometheusMeterRegistry metrics = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        metrics.config().commonTags("worker", s.workerName());
        new JvmMemoryMetrics().bindTo(metrics);
        new JvmGcMetrics().bindTo(metrics);
        AtomicReference<Worker> current = new AtomicReference<>();
        Admin admin = new Admin(s.port(), metrics, current::get);

        Thread main = Thread.currentThread();
        AtomicReference<Boolean> stopping = new AtomicReference<>(false);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            stopping.set(true);
            Worker w = current.get();
            if (w != null) w.stop();
            try {
                main.join(20_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));

        CheckpointStore store = new CheckpointStore(db);
        while (!stopping.get()) {
            try (Worker w = new Worker(s, store, metrics, System::currentTimeMillis)) {
                current.set(w);
                if (stopping.get()) break;
                w.run();
            } catch (Exception e) {
                log.warn("the worker ended and starts again from the last checkpoint", e);
                Thread.sleep(2_000);
            }
        }
        admin.close();
        db.close();
        log.info("stopped");
    }

    private static HikariDataSource database(Settings s) {
        HikariConfig c = new HikariConfig();
        c.setJdbcUrl(s.dbUrl());
        c.setUsername(s.dbUser());
        c.setPassword(s.dbPassword());
        c.setMaximumPoolSize(3);
        c.setConnectionTimeout(3_000);
        c.setInitializationFailTimeout(60_000);
        c.addDataSourceProperty("socketTimeout", "20");
        c.addDataSourceProperty("ApplicationName", s.workerName());
        return new HikariDataSource(c);
    }
}
