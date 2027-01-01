package com.jkbootup.metrics.bench;

import com.jkbootup.metrics.chunk.XorChunk;
import com.jkbootup.metrics.index.MemIndex;
import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Matcher;
import com.jkbootup.metrics.model.Points;
import com.jkbootup.metrics.query.Engine;
import com.jkbootup.metrics.storage.Block;
import com.jkbootup.metrics.storage.Head;
import com.jkbootup.metrics.storage.StoreOptions;
import com.jkbootup.metrics.storage.Tsdb;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Random;
import java.util.function.IntToDoubleFunction;

/** Prints the numbers of tests/performance/results.md. Run with {@code ./gradlew test -PwithBench --tests '*StoreBench'}. */
@Tag("bench")
class StoreBench {
    private static final long STEP = 15_000;

    @TempDir
    Path dir;

    private static double ms(long since) {
        return (System.nanoTime() - since) / 1e6;
    }

    @Test
    void bytesPerSampleByKindOfSeries() {
        Random r = new Random(1);
        double[] walk = {50};
        long[] count = {0};
        print("constant", i -> 1, 0);
        print("counter, 0 to 200 a scrape", i -> count[0] += r.nextInt(200), 0);
        print("same, 0 to 20 ms of jitter", i -> count[0] += r.nextInt(200), 20);
        print("gauge with one decimal", i -> Math.round((walk[0] += r.nextGaussian()) * 10) / 10.0, 0);
        print("random doubles", i -> r.nextDouble(), 0);
    }

    private static void print(String name, IntToDoubleFunction f, int jitter) {
        Random r = new Random(2);
        long bytes = 0, samples = 0;
        for (int c = 0; c < 200; c++) {
            XorChunk x = new XorChunk();
            for (int i = 0; i < XorChunk.MAX_SAMPLES; i++) x.append(1_767_225_600_000L + i * STEP + (jitter == 0 ? 0 : r.nextInt(jitter)), f.applyAsDouble(i));
            bytes += x.byteLength();
            samples += x.count();
        }
        System.out.printf("BENCH bytes/sample %-28s %.2f%n", name, bytes / (double) samples);
    }

    @Test
    void longerChunksAreSmallerButSlowerToEnter() {
        for (int size : new int[]{15, 30, 60, 120, 240, 480, 960}) {
            Random r = new Random(3);
            XorChunk x = new XorChunk();
            double v = 0;
            for (int i = 0; i < size; i++) x.append(1_767_225_600_000L + i * STEP, v += r.nextInt(200));
            byte[] b = x.toBytes();
            long last = x.maxTime(), t = 0;
            int rounds = 2_000_000 / size;
            for (int k = 0; k < 2 * rounds; k++) {
                if (k == rounds) t = System.nanoTime();
                XorChunk.read(b, size, last, last, new Points(1));
            }
            System.out.printf("BENCH chunk of %3d samples: %.2f bytes/sample, %.2f us to read its last sample%n", size, b.length / (double) size, ms(t) * 1000 / rounds);
        }
    }

    @Test
    void appendReplayAndCut() throws Exception {
        int targets = 200, perTarget = 500, rounds = 500;
        long start = 1_767_225_600_000L;
        Clock clock = Clock.offset(Clock.systemUTC(), java.time.Duration.ofDays(3650));
        Head.Batch[] known = new Head.Batch[targets];
        Labels[][] labels = new Labels[targets][perTarget];
        for (int t = 0; t < targets; t++)
            for (int i = 0; i < perTarget; i++) labels[t][i] = Labels.of(Labels.NAME, "metric_" + i % 50, "instance", "host" + t, "job", "node", "part", "p" + i / 50);
        try (Tsdb db = new Tsdb(dir, StoreOptions.defaults(), clock)) {
            Head.Batch.Entry[][] entries = new Head.Batch.Entry[targets][perTarget];
            long begin = System.nanoTime();
            for (int k = 0; k < rounds; k++) for (int t = 0; t < targets; t++) {
                Head.Batch b = new Head.Batch();
                for (int i = 0; i < perTarget; i++) {
                    double v = i % 4 == 0 ? k % 7 : (double) k * (i + t);
                    if (entries[t][i] == null) {
                        b.add(labels[t][i], start + k * STEP, v);
                        entries[t][i] = b.last();
                    } else b.add(entries[t][i], start + k * STEP, v);
                }
                db.append(b);
            }
            double took = ms(begin);
            long n = (long) targets * perTarget * rounds;
            System.out.printf("BENCH append: %,d samples of %,d series in %.0f ms = %,.0f a second, one thread%n", n, targets * perTarget, took, n / took * 1000);
            System.gc();
            System.out.printf("BENCH head: %,d bytes of chunks, %,d bytes of heap in use, log %,d bytes%n", db.head().chunkBytes(),
                    Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory(), db.walBytes());
        }
        long begin = System.nanoTime();
        try (Tsdb db = new Tsdb(dir, StoreOptions.defaults(), clock)) {
            System.out.printf("BENCH replay: %.0f ms for %d records%n", ms(begin), db.replay().records());
            long t = System.nanoTime();
            Engine e = new Engine(db, Long.MAX_VALUE, 60_000);
            for (int k = 0; k < 20; k++) e.range("sum by (instance) (rate(metric_7[5m]))", start + 3_600_000, start + 7_200_000, 15_000);
            System.out.printf("BENCH graph of 240 steps over 2 000 series: %.1f ms%n", ms(t) / 20);
        }
    }

    @Test
    void aQuarterOfAYearFromRawAndFromCoarseBlocks() throws Exception {
        long start = 1_767_225_600_000L / 64_800_000 * 64_800_000, days = 90;
        Clock clock = Clock.offset(Clock.systemUTC(), java.time.Duration.ofDays(3650));
        StoreOptions keep = StoreOptions.defaults().withRetention(java.time.Duration.ofDays(400), 0);
        try (Tsdb db = new Tsdb(dir, keep, clock)) {
            Random r = new Random(4);
            double[] c = new double[10];
            long begin = System.nanoTime();
            for (long t = start; t < start + days * 86_400_000; t += STEP) {
                Head.Batch b = new Head.Batch();
                for (int i = 0; i < 10; i++) b.add(Labels.of(Labels.NAME, "c", "i", "" + i), t, c[i] += r.nextInt(100));
                db.append(b);
                if ((t - start) % 7_200_000 == 0) db.maintain();
            }
            db.maintain();
            System.out.printf("BENCH backfill of %d days, 10 series: %.0f ms, %d blocks%n", days, ms(begin), db.blocks().size());
            for (long res : new long[]{0, 300_000, 3_600_000}) {
                long bytes = 0, n = 0;
                for (Block b : db.blocks()) if (b.meta().resolution() == res) {
                    bytes += b.bytes();
                    n += b.meta().samples();
                }
                System.out.printf("BENCH resolution %4d s: %,d points a series, %,d bytes%n", res / 1000, n / 10, bytes);
            }
            for (long res : new long[]{0, 300_000, 3_600_000}) {
                long t = 0;
                for (int k = 0; k < 6; k++) {
                    if (k == 3) t = System.nanoTime();
                    db.select(List.of(Matcher.eq(Labels.NAME, "c")), start, start + days * 86_400_000, com.jkbootup.metrics.storage.Want.COUNTER, res, Long.MAX_VALUE);
                }
                System.out.printf("BENCH read %d days of 10 series at resolution %d s: %.1f ms%n", days, res / 1000, ms(t) / 3);
            }
        }
    }

    @Test
    void findingSeriesInTheIndex() {
        MemIndex ix = new MemIndex();
        for (int i = 0; i < 1_000_000; i++) ix.add(i, Labels.of(Labels.NAME, "metric_" + i % 500, "instance", "host" + i / 500, "job", "job" + i / 100_000));
        for (List<Matcher> m : List.of(List.of(Matcher.eq(Labels.NAME, "metric_7"), Matcher.eq("instance", "host42")),
                List.of(Matcher.eq(Labels.NAME, "metric_7"), Matcher.eq("job", "job3")),
                List.of(Matcher.eq(Labels.NAME, "metric_7"), new Matcher("instance", Matcher.Op.RE, "host1.*")))) {
            long t = 0;
            int n = 0;
            for (int k = 0; k < 400; k++) {
                if (k == 200) t = System.nanoTime();
                n = ix.select(m).length;
            }
            System.out.printf("BENCH select %s from 1 000 000 series: %d found, %.0f us%n", m, n, ms(t) * 1000 / 200);
        }
    }
}
