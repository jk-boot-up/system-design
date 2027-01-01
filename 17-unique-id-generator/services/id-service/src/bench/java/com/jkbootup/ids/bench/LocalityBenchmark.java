package com.jkbootup.ids.bench;

import com.jkbootup.ids.core.SnowflakeGenerator;
import com.jkbootup.ids.core.UuidV7Generator;
import com.jkbootup.ids.core.WorkerWindow;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.postgresql.PGConnection;

/**
 * Fills one table for each kind of identifier and asks PostgreSQL what the primary key cost. Only the key differs: same rows, same order of arrival, same
 * batches of 1000.
 *
 * <p>The time of the identifiers is simulated at 2000 rows a second, because a loader that writes much faster would put far more rows into one
 * millisecond than a real system has, and would make the ordered kinds look better than they are.
 */
public final class LocalityBenchmark {
    static final int BATCH = 1000;
    static final int RECENT = 1000;

    static final AtomicLong ROW = new AtomicLong();

    static long simulatedClock() {
        return 1_798_711_200_000L + ROW.get() / 2;
    }

    /** A caller asks for this many identifiers at once and uses them up one by one, as the API catalogue advises. */
    static final int HELD = 100;

    /**
     * Eight callers insert in random turn, each from its own batch. At 2000 rows a second a batch lasts 400 ms, so an identifier is up to that old when its
     * row arrives: the order of the keys is good, but not perfect, as in a real system.
     */
    static Supplier<Object> fromBatches(java.util.function.IntFunction<Object[]> fetch) {
        Random turn = new Random(17);
        Object[][] held = new Object[8][];
        int[] used = new int[8];
        return () -> {
            int node = turn.nextInt(8);
            if (held[node] == null || used[node] == HELD) {
                held[node] = fetch.apply(node);
                used[node] = 0;
            }
            return held[node][used[node]++];
        };
    }

    /** PostgreSQL makes a checkpoint every five minutes unless told otherwise; at 2000 rows a second that is once in 600,000 rows. */
    static final int ROWS_PER_CHECKPOINT = 600_000;

    record Kind(String name, String type, Supplier<Supplier<Object>> ids) {}

    static SnowflakeGenerator worker(int number) {
        SnowflakeGenerator g = new SnowflakeGenerator(LocalityBenchmark::simulatedClock, 50, 0);
        g.open(new WorkerWindow(number, 1, 0, Long.MAX_VALUE - 1, -1));
        return g;
    }

    static final Kind[] KINDS = {
        new Kind("number series, one node", "bigint", () -> {
            AtomicLong n = new AtomicLong();
            return n::incrementAndGet;
        }),
        new Kind("number series, eight nodes", "bigint", () -> {
            // every node counts inside its own range of 10,000 numbers, as the allocator does
            long[] next = new long[8], end = new long[8];
            AtomicLong db = new AtomicLong();
            return () -> {
                int node = (int) (ROW.get() % 8);
                if (next[node] == end[node]) {
                    next[node] = db.getAndAdd(10_000);
                    end[node] = next[node] + 10_000;
                }
                return next[node]++;
            };
        }),
        new Kind("snowflake, eight nodes", "bigint", () -> {
            SnowflakeGenerator[] nodes = new SnowflakeGenerator[8];
            for (int i = 0; i < 8; i++) nodes[i] = worker(i * 100);
            return fromBatches(node -> java.util.Arrays.stream(nodes[node].next(HELD).toArray()).boxed().toArray());
        }),
        new Kind("random 64-bit number", "bigint", () -> {
            Random r = new Random(17);
            return () -> r.nextLong() >>> 1;
        }),
        new Kind("UUID version 7, eight nodes", "uuid", () -> {
            UuidV7Generator[] nodes = new UuidV7Generator[8];
            for (int i = 0; i < 8; i++) nodes[i] = new UuidV7Generator(LocalityBenchmark::simulatedClock, new Random(i));
            return fromBatches(node -> nodes[node].next(HELD));
        }),
        new Kind("UUID version 4", "uuid", () -> {
            Random r = new Random(17);
            return () -> new UUID(r.nextLong() & ~0xF000L | 0x4000, r.nextLong() >>> 2 | 1L << 63);
        }),
    };

    public static void main(String[] args) throws Exception {
        int rows = Integer.parseInt(args[0]);
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:20733/bench", "bench", "bench"); Statement s = c.createStatement()) {
            s.execute("CREATE EXTENSION IF NOT EXISTS pgstattuple");
            System.out.printf("%,d rows each, batches of %d, shared_buffers %s%n%n", rows, BATCH, one(s, "SHOW shared_buffers"));
            System.out.printf("%-30s %9s %10s %10s %9s %12s %14s %14s%n", "key", "seconds", "index MB", "leaf full", "WAL MB", "page reads", "last 10% rows/s", "recent: blocks");
            for (Kind k : KINDS) run(c, s, k, rows);
        }
    }

    static void run(Connection c, Statement s, Kind k, int rows) throws Exception {
        s.execute("DROP TABLE IF EXISTS t");
        s.execute("CREATE TABLE t (id " + k.type() + " PRIMARY KEY, customer int NOT NULL, amount int NOT NULL, note text NOT NULL)");
        s.execute("CHECKPOINT");                        // every table starts with the same obligation to log full pages
        ROW.set(0);
        Supplier<Object> ids = k.ids().get();
        long wal = number(s, "SELECT pg_wal_lsn_diff(pg_current_wal_insert_lsn(), '0/0')");
        long start = System.nanoTime(), lastTenth = 0;
        StringBuilder recent = new StringBuilder();
        for (int done = 0; done < rows; done += BATCH) {
            if (done > 0 && done % ROWS_PER_CHECKPOINT == 0) s.execute("CHECKPOINT");
            if (done == rows / 10 * 9) lastTenth = System.nanoTime();
            StringBuilder sb = new StringBuilder(BATCH * 100);
            for (int i = 0; i < BATCH; i++) {
                Object id = ids.get();
                long n = ROW.incrementAndGet();
                sb.append(id).append('\t').append(n % 50_000).append('\t').append(n % 997).append("\tan order with a note of ordinary length\n");
                if (n > rows - RECENT) recent.append(recent.isEmpty() ? "" : ",").append('\'').append(id).append('\'');
            }
            c.unwrap(PGConnection.class).getCopyAPI().copyIn("COPY t FROM STDIN", new StringReader(sb.toString()));
        }
        long end = System.nanoTime();
        long walMb = (number(s, "SELECT pg_wal_lsn_diff(pg_current_wal_insert_lsn(), '0/0')") - wal) >> 20;
        s.execute("SELECT pg_stat_force_next_flush()");
        long reads = number(s, "SELECT idx_blks_read FROM pg_statio_user_indexes WHERE relname = 't'");
        double indexMb = number(s, "SELECT pg_relation_size('t_pkey')") / 1048576.0;
        double full = Double.parseDouble(one(s, "SELECT avg_leaf_density FROM pgstatindex('t_pkey')"));
        // How many index and table blocks the thousand newest rows are spread over: what a "latest orders" page has to load.
        s.execute("SET enable_seqscan = off");
        s.execute("VACUUM ANALYZE t");
        long blocks = number(s, "SELECT count(DISTINCT (ctid::text::point)[0]) FROM t WHERE id = ANY(ARRAY[" + recent + "]::" + k.type() + "[])");
        long leaves = leavesOf(s, k, recent.toString());
        System.out.printf("%-30s %9.1f %10.1f %9.1f%% %9d %,12d %,15.0f %8d + %d%n", k.name(), (end - start) / 1e9, indexMb, full, walMb, reads,
                rows / 10 / ((end - lastTenth) / 1e9), leaves, blocks);
    }

    /** Distinct leaf pages: shared blocks that an index-only scan of the thousand keys touches in a cold cache, less the upper levels. */
    static long leavesOf(Statement s, Kind k, String recent) throws Exception {
        String sql = "EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT) SELECT id FROM t WHERE id = ANY(ARRAY[" + recent + "]::" + k.type() + "[])";
        try (ResultSet r = s.executeQuery(sql)) {
            while (r.next()) {
                String line = r.getString(1).strip();
                if (line.startsWith("Buffers:")) {
                    long total = 0;
                    for (String word : line.substring(line.indexOf("shared")).split(" ")) if (word.startsWith("hit=") || word.startsWith("read=")) total += Long.parseLong(word.substring(word.indexOf('=') + 1));
                    return total;
                }
            }
        }
        return -1;
    }

    static String one(Statement s, String sql) throws Exception {
        try (ResultSet r = s.executeQuery(sql)) {
            r.next();
            return r.getString(1);
        }
    }

    static long number(Statement s, String sql) throws Exception {
        return Long.parseLong(one(s, sql).split("\\.")[0]);
    }
}
