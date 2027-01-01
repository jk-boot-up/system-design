package com.jkbootup.payment.service;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The numbers behind the decision records, on plain JDBC so that only the database is measured. Durable commits (fsync on), 16 connections, one fee
 * account that every payment touches. Run with: ./gradlew test -Pmeasure
 */
@Tag("measure")
class DesignChoicesMeasured {
    private static final int THREADS = 16, SECONDS = 8;
    private static PostgreSQLContainer pg;

    interface Work { void run(Connection c, int thread, int i) throws SQLException; }

    @BeforeAll static void start() throws SQLException {
        pg = new PostgreSQLContainer("postgres:18.7-alpine").withCommand("postgres", "-c", "shared_buffers=128MB", "-c", "max_connections=60");
        pg.start();
        try (Connection c = connect()) {
            c.createStatement().execute("""
                    CREATE TABLE acc (id int PRIMARY KEY, balance bigint NOT NULL);
                    INSERT INTO acc SELECT i, 0 FROM generate_series(0, 1000) i;
                    CREATE TABLE line (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, journal bigint NOT NULL, account int NOT NULL REFERENCES acc, amount bigint NOT NULL);
                    CREATE INDEX ON line (account, id) INCLUDE (amount);
                    CREATE INDEX ON line (journal);
                    CREATE SEQUENCE jid;
                    CREATE TABLE wallet (id int PRIMARY KEY);
                    CREATE TABLE wallet_line (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, wallet int NOT NULL, amount bigint NOT NULL);
                    CREATE INDEX ON wallet_line (wallet);
                    """);
        }
    }
    @AfterAll static void stop() { pg.stop(); }
    private static Connection connect() throws SQLException { return DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword()); }

    private static void measure(String name, Work w) throws Exception {
        long[][] times = new long[THREADS][];
        LongAdder done = new LongAdder();
        try (var pool = Executors.newFixedThreadPool(THREADS)) {
            CountDownLatch ready = new CountDownLatch(THREADS), go = new CountDownLatch(1);
            for (int t = 0; t < THREADS; t++) {
                int id = t;
                pool.submit(() -> {
                    long[] mine = new long[400_000];
                    int n = 0;
                    try (Connection c = connect()) {
                        c.setAutoCommit(false);
                        for (int i = 0; i < 50; i++) { w.run(c, id, i); c.commit(); }        // warm the plans
                        ready.countDown(); go.await();
                        long end = System.nanoTime() + SECONDS * 1_000_000_000L;
                        while (System.nanoTime() < end && n < mine.length) { long s = System.nanoTime(); w.run(c, id, n); c.commit(); mine[n++] = System.nanoTime() - s; }
                    }
                    times[id] = Arrays.copyOf(mine, n);
                    done.add(n);
                    return null;
                });
            }
            ready.await(); go.countDown();
        }
        long[] all = Arrays.stream(times).flatMapToLong(Arrays::stream).sorted().toArray();
        System.out.printf("MEASURED %-58s %7.0f/s  p50 %6.2f ms  p95 %6.2f ms  p99 %6.2f ms%n", name, done.sum() / (double) SECONDS, at(all, .50), at(all, .95), at(all, .99));
    }
    private static double at(long[] sorted, double p) { return sorted[(int) Math.min(sorted.length - 1, sorted.length * p)] / 1e6; }

    private static void lines(Connection c, int thread, int i) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("WITH j AS (SELECT nextval('jid') AS id) INSERT INTO line (journal, account, amount) SELECT j.id, a, m FROM j, (VALUES (1, 10000), (?, -9680), (0, -320)) v(a, m)")) {
            s.setInt(1, 2 + (thread * 61 + i) % 900);
            s.executeUpdate();
        }
    }

    @Test void ledgerOrBalanceColumn() throws Exception {
        measure("lines only: three inserts", DesignChoicesMeasured::lines);
        measure("lines, and the balance of one shared account updated", (c, t, i) -> {
            lines(c, t, i);
            try (PreparedStatement s = c.prepareStatement("UPDATE acc SET balance = balance - 320 WHERE id = 0")) { s.executeUpdate(); }
            // What a payment does after booking (its own row, the event) while it still holds the shared row.
            try (PreparedStatement s = c.prepareStatement("UPDATE acc SET balance = balance - 9680 WHERE id = ?")) { s.setInt(1, 2 + (t * 61 + i) % 900); s.executeUpdate(); }
        });
    }

    @Test void readingABalance() throws Exception {
        try (Connection c = connect()) {
            c.createStatement().execute("INSERT INTO line (journal, account, amount) SELECT -g, 1000, 1 FROM generate_series(1, 1000000) g; VACUUM ANALYZE line".split(";")[0]);
            c.createStatement().execute("VACUUM ANALYZE line");
            for (int n : new int[] {100, 1_000, 10_000, 100_000, 1_000_000}) {
                long[] t = new long[21];
                for (int i = 0; i < t.length; i++) {
                    long s = System.nanoTime();
                    try (ResultSet r = c.createStatement().executeQuery("SELECT sum(amount) FROM line WHERE account = 1000 AND id > (SELECT max(id) FROM line WHERE account = 1000) - " + n)) { r.next(); }
                    t[i] = System.nanoTime() - s;
                }
                Arrays.sort(t);
                System.out.printf("MEASURED balance from %,d lines: median %.2f ms%n", n, t[10] / 1e6);
            }
        }
    }

    /** 200 wallets with 1,000 each; for every wallet eight payouts of 400 at the same moment. Two fit, three would be money that is not there. */
    @Test void threeWaysToDecideOnABalance() throws Exception {
        for (String way : new String[] {"read committed, no lock", "read committed, account locked", "serializable, retried"}) {
            boolean lock = way.contains("locked"), serial = way.startsWith("serializable");
            AtomicInteger overdrawn = new AtomicInteger(), retries = new AtomicInteger();
            try (Connection c = connect()) { c.createStatement().execute("TRUNCATE wallet, wallet_line; INSERT INTO wallet SELECT generate_series(1, 200); INSERT INTO wallet_line (wallet, amount) SELECT id, 1000 FROM wallet; ANALYZE wallet_line"); }
            long start = System.nanoTime();
            try (var pool = Executors.newFixedThreadPool(8)) {
                var barrier = new java.util.concurrent.CyclicBarrier(8);
                for (int t = 0; t < 8; t++) pool.submit(() -> {
                    try (Connection c = connect()) {
                        c.setAutoCommit(false);
                        c.setTransactionIsolation(serial ? Connection.TRANSACTION_SERIALIZABLE : Connection.TRANSACTION_READ_COMMITTED);
                        for (int w = 1; w <= 200; w++) {
                            barrier.await();
                            while (true) {
                                try {
                                    if (lock) c.createStatement().execute("SELECT 1 FROM wallet WHERE id = " + w + " FOR NO KEY UPDATE");
                                    long balance;
                                    try (ResultSet r = c.createStatement().executeQuery("SELECT sum(amount) FROM wallet_line WHERE wallet = " + w)) { r.next(); balance = r.getLong(1); }
                                    if (balance >= 400) c.createStatement().execute("INSERT INTO wallet_line (wallet, amount) VALUES (" + w + ", -400)");
                                    c.commit();
                                    break;
                                } catch (SQLException e) { c.rollback(); if (!"40001".equals(e.getSQLState())) throw e; retries.incrementAndGet(); }
                            }
                        }
                    } catch (Exception e) { barrier.reset(); throw new IllegalStateException(e); }
                    return null;
                });
            }
            long ms = (System.nanoTime() - start) / 1_000_000;
            try (Connection c = connect(); ResultSet r = c.createStatement().executeQuery("SELECT count(*) FROM (SELECT wallet FROM wallet_line GROUP BY wallet HAVING sum(amount) < 0) x")) { r.next(); overdrawn.set(r.getInt(1)); }
            System.out.printf("MEASURED %-34s overdrawn wallets %3d of 200, retries %4d, %5d ms for 1,600 decisions%n", way, overdrawn.get(), retries.get(), ms);
            if (!way.contains("no lock")) org.assertj.core.api.Assertions.assertThat(overdrawn.get()).isZero();
        }
    }
}
