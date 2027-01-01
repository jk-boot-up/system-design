package com.jkbootup.metrics.server;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.query.Engine;
import com.jkbootup.metrics.query.Value;
import com.jkbootup.metrics.storage.Block;
import com.jkbootup.metrics.storage.Head;
import com.jkbootup.metrics.storage.StoreOptions;
import com.jkbootup.metrics.storage.Tsdb;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The same samples in PostgreSQL and in our store: do they agree, and what does each byte and each millisecond cost? */
@Tag("containers")
class PostgresYardstickIT {
    private static final int SERIES = 1000, SAMPLES = 960;           // four hours at 15 s
    private static final long STEP = 15_000;

    @TempDir
    Path dir;

    @Test
    void bothGiveTheSameAnswerAndOursIsMuchSmaller() throws Exception {
        long start = (System.currentTimeMillis() - 5 * 3_600_000) / 7_200_000 * 7_200_000;
        double[][] v = new double[SERIES][SAMPLES];
        Random r = new Random(7);
        for (double[] s : v) {
            double x = 0;
            int busy = 1 + r.nextInt(200);
            for (int i = 0; i < SAMPLES; i++) s[i] = x += r.nextInt(busy);
        }
        try (PostgreSQLContainer pg = new PostgreSQLContainer("postgres:18.7-alpine")) {
            pg.start();
            try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
                 Tsdb db = new Tsdb(dir, StoreOptions.defaults().withBlock(Duration.ofHours(2), List.of()), Clock.systemUTC())) {
                c.setAutoCommit(false);
                long t = System.nanoTime();
                try (Statement s = c.createStatement()) {
                    s.execute("create table series (id int primary key, job text not null, instance text not null)");
                    s.execute("create table samples (series_id int not null, ts timestamptz not null, value double precision not null, primary key (series_id, ts))");
                }
                try (PreparedStatement p = c.prepareStatement("insert into series values (?, ?, ?)")) {
                    for (int i = 0; i < SERIES; i++) {
                        p.setInt(1, i);
                        p.setString(2, "job" + i % 10);
                        p.setString(3, "host" + i);
                        p.addBatch();
                    }
                    p.executeBatch();
                }
                // One statement per scrape round, arrays instead of rows: about the fastest that plain SQL offers without COPY.
                try (PreparedStatement p = c.prepareStatement("insert into samples select i, to_timestamp(?), x from unnest(?::int[], ?::float8[]) as t(i, x)")) {
                    Integer[] ids = new Integer[SERIES];
                    for (int i = 0; i < SERIES; i++) ids[i] = i;
                    for (int k = 0; k < SAMPLES; k++) {
                        Double[] row = new Double[SERIES];
                        for (int i = 0; i < SERIES; i++) row[i] = v[i][k];
                        p.setDouble(1, (start + k * STEP) / 1000.0);
                        p.setArray(2, c.createArrayOf("int4", ids));
                        p.setArray(3, c.createArrayOf("float8", row));
                        p.executeUpdate();
                        c.commit();
                    }
                }
                double pgWrite = ms(t);

                t = System.nanoTime();
                Labels[] labels = new Labels[SERIES];
                for (int i = 0; i < SERIES; i++) labels[i] = Labels.of(Labels.NAME, "work_total", "job", "job" + i % 10, "instance", "host" + i);
                for (int k = 0; k < SAMPLES; k++) {
                    Head.Batch b = new Head.Batch();
                    for (int i = 0; i < SERIES; i++) b.add(labels[i], start + k * STEP, v[i][k]);
                    db.append(b);
                    db.sync();
                }
                double ourWrite = ms(t);
                db.maintain();
                Block block = db.blocks().getFirst();

                long pgBytes;
                try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("select pg_total_relation_size('samples')")) {
                    rs.next();
                    pgBytes = rs.getLong(1);
                }
                double pgPer = pgBytes / (double) (SERIES * SAMPLES), ourPer = block.bytes() / (double) block.meta().samples();

                long from = start + 3_600_000 - 300_000 + 1, to = start + 3_600_000;
                double fromSql = 0, sqlMs = 0, ourMs = 0, ours = 0;
                Engine engine = new Engine(db, 10_000_000, 60_000);
                for (int round = 0; round < 30; round++) {
                    t = System.nanoTime();
                    try (PreparedStatement p = c.prepareStatement("select sum(value) from samples join series on series.id = series_id where job = 'job3' and ts between to_timestamp(?) and to_timestamp(?)")) {
                        p.setDouble(1, from / 1000.0);
                        p.setDouble(2, to / 1000.0);
                        try (ResultSet rs = p.executeQuery()) {
                            rs.next();
                            fromSql = rs.getDouble(1);
                        }
                    }
                    sqlMs = ms(t);
                    t = System.nanoTime();
                    ours = ((Value.Vector) engine.instant("sum(sum_over_time(work_total{job=\"job3\"}[5m]))", to).value()).rows().getFirst().values()[0];
                    ourMs = ms(t);
                }
                System.out.printf("YARDSTICK postgres: %d samples; write %.0f ms sql, %.0f ms ours; %.1f bytes/sample sql, %.2f ours (%.0f times less); last of 30 queries %.2f ms sql, %.2f ms ours%n",
                        SERIES * SAMPLES, pgWrite, ourWrite, pgPer, ourPer, pgPer / ourPer, sqlMs, ourMs);
                assertEquals(fromSql, ours, Math.abs(fromSql) * 1e-12);
                assertTrue(ourPer * 10 < pgPer, "expected at least ten times less");
            }
        }
    }

    private static double ms(long since) {
        return (System.nanoTime() - since) / 1e6;
    }
}
