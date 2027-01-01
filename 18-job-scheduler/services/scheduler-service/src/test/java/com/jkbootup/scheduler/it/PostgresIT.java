package com.jkbootup.scheduler.it;

import com.jkbootup.scheduler.SchedulerProperties;
import com.jkbootup.scheduler.core.MisfirePolicy;
import com.jkbootup.scheduler.core.Shards;
import com.jkbootup.scheduler.node.ReadySignal;
import com.jkbootup.scheduler.node.SchedulerNode;
import com.jkbootup.scheduler.store.DbClock;
import com.jkbootup.scheduler.store.FireStore;
import com.jkbootup.scheduler.store.JobSpec;
import com.jkbootup.scheduler.store.JobSpec.TaskSpec;
import com.jkbootup.scheduler.store.JobStore;
import com.jkbootup.scheduler.store.ShardStore;
import com.jkbootup.scheduler.store.TaskStore;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.random.RandomGenerator;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** One PostgreSQL for all integration tests, emptied before each. The stores are built by hand, so a test can have as many scheduler nodes as it wants. */
@Tag("containers")
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
abstract class PostgresIT {
    static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:18.7-alpine");
    static final HikariDataSource SOURCE;

    static {
        PG.start();
        HikariConfig c = new HikariConfig();
        c.setJdbcUrl(PG.getJdbcUrl() + "&reWriteBatchedInserts=true&socketTimeout=30");
        c.setUsername(PG.getUsername());
        c.setPassword(PG.getPassword());
        c.setMaximumPoolSize(24);
        SOURCE = new HikariDataSource(c);
        Flyway.configure().dataSource(SOURCE).load().migrate();
    }

    final JdbcTemplate sql = new JdbcTemplate(SOURCE);
    final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(SOURCE));
    final RandomGenerator random = () -> ThreadLocalRandom.current().nextLong();
    final DbClock clock = clock(Duration.ZERO);
    final JobStore jobs = new JobStore(JdbcClient.create(SOURCE), tx, clock, random);
    final FireStore fire = new FireStore(sql, tx, random);
    final TaskStore tasks = new TaskStore(sql, tx, random);
    final ShardStore shards = new ShardStore(JdbcClient.create(SOURCE), tx);

    @BeforeEach
    void empty() {
        sql.execute("TRUNCATE job, scheduler_node CASCADE");
        sql.execute("UPDATE shard_lease SET owner = NULL, epoch = 0, lease_until = '-infinity'");
        clock.sync();
    }

    static DbClock clock(Duration wrongBy) {
        DbClock c = new DbClock(JdbcClient.create(SOURCE), Clock.offset(Clock.systemUTC(), wrongBy));
        c.sync();
        return c;
    }

    /** Short leases, so that a takeover takes seconds. */
    SchedulerNode node(String name, Duration clockWrongBy) {
        var p = new SchedulerProperties(name, true, Duration.ofSeconds(4), Duration.ofMillis(500), Duration.ofSeconds(60), Duration.ofSeconds(1), Duration.ofMillis(10), 500, 2,
                Duration.ofSeconds(2), Duration.ofMillis(100), Duration.ofMillis(200), Duration.ofDays(7), 10_000, Duration.ZERO, "t:0123456789abcdef", "0123456789abcdef");
        SchedulerNode n = new SchedulerNode(p, SOURCE, clock(clockWrongBy), shards, fire, tasks, new ReadySignal(), new SimpleMeterRegistry());
        n.start();
        return n;
    }

    /** All 64 shards for a node that exists only by name, for tests that call the firing code themselves. */
    Map<Integer, Long> own(String node) { return new HashMap<>(shards.acquire(node, Duration.ofSeconds(30), Shards.COUNT)); }

    static TaskSpec task(String key, String... dependsOn) { return new TaskSpec(key, "noop", "{}", List.of(dependsOn), 3, 10, 50, 60_000); }

    static JobSpec once(String name, Instant at, TaskSpec... t) { return new JobSpec(name, null, "UTC", at, MisfirePolicy.FIRE_ONCE, 5_000, 24, true, 0, 5, t.length == 0 ? List.of(task("main")) : List.of(t)); }

    static JobSpec cron(String name, String cron, MisfirePolicy p, boolean overlap) { return new JobSpec(name, cron, "UTC", null, p, 1_000, 24, overlap, 0, 5, List.of(task("main"))); }

    JobStore.Job put(JobSpec s) { return jobs.put("t", s, 10_000); }

    int count(String query, Object... args) { return sql.queryForObject(query, Integer.class, args); }

    static void until(Duration limit, BooleanSupplier c) {
        long end = System.nanoTime() + limit.toNanos();
        while (!c.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("waited longer than " + limit);
            try { Thread.sleep(20); } catch (InterruptedException e) { throw new AssertionError(e); }
        }
    }
}
