package com.jkbootup.metrics.storage;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Matcher;
import com.jkbootup.metrics.model.Points;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TsdbTest {
    private static final long BLOCK = 600_000, STEP = 15_000, T0 = 1_767_225_600_000L / 5_400_000 * 5_400_000;
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(T0).plus(Duration.ofDays(365)), ZoneOffset.UTC);
    private static final StoreOptions OPTIONS = StoreOptions.defaults().withBlock(Duration.ofMillis(BLOCK),
            List.of(new StoreOptions.Downsample(Duration.ofMinutes(1), Duration.ofDays(90))));

    @TempDir
    Path dir;

    private Tsdb open() throws IOException {
        return new Tsdb(dir, OPTIONS, CLOCK);
    }

    private static Labels series(int i) {
        return Labels.of(Labels.NAME, "m", "i", String.valueOf(i));
    }

    /** Values depend on series and time only, so that any part of the store can be checked without remembering what was written. */
    private static double value(int series, long t) {
        return series * 1000 + (t - T0) / STEP % 97;
    }

    private static void fill(Tsdb db, int series, long from, long to) throws IOException {
        for (long t = from; t < to; t += STEP) {
            Head.Batch b = new Head.Batch();
            for (int i = 0; i < series; i++) b.add(series(i), t, value(i, t));
            db.append(b);
        }
    }

    private static TreeMap<Labels, Points> all(Tsdb db) {
        return db.select(List.of(Matcher.eq(Labels.NAME, "m")), T0 - 1, T0 + 1000 * BLOCK, Want.VALUES, 0, Long.MAX_VALUE);
    }

    private static void assertComplete(Tsdb db, int series, long from, long to) {
        TreeMap<Labels, Points> got = all(db);
        assertEquals(series, got.size());
        for (int i = 0; i < series; i++) {
            Points p = got.get(series(i));
            assertEquals((to - from) / STEP, p.size(), "samples of series " + i);
            for (int k = 0; k < p.size(); k++) {
                assertEquals(from + k * STEP, p.time(k));
                assertEquals(value(i, p.time(k)), p.value(k));
            }
        }
    }

    private static void copy(Path from, Path to) throws IOException {
        try (var s = Files.walk(from)) {
            for (Path p : s.toList()) {
                Path q = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(q);
                else Files.copy(p, q, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    @Test
    void nothingChangesForReadersWhenDataMovesFromTheHeadToBlocksAndIsMerged() throws IOException {
        long end = T0 + 10 * BLOCK;
        try (Tsdb db = open()) {
            fill(db, 7, T0, end);
            assertComplete(db, 7, T0, end);
            db.maintain();
            assertTrue(db.cuts() >= 9, "blocks cut: " + db.cuts());
            assertTrue(db.compactions() >= 4, "merges: " + db.compactions());
            assertComplete(db, 7, T0, end);
        }
        try (Tsdb db = open()) {
            assertComplete(db, 7, T0, end);
        }
    }

    @Test
    void aStoreThatWasNeverClosedLosesNothing() throws IOException {
        Tsdb killed = open();                                        // no close(): the process is gone
        fill(killed, 3, T0, T0 + BLOCK);
        try (Tsdb db = open()) {
            assertEquals(3, db.head().seriesCount());
            assertComplete(db, 3, T0, T0 + BLOCK);
            fill(db, 3, T0 + BLOCK, T0 + BLOCK + 10 * STEP);
        }
        try (Tsdb db = open()) {
            assertComplete(db, 3, T0, T0 + BLOCK + 10 * STEP);
        }
    }

    @Test
    void aCrashBetweenWritingTheBlockAndShorteningTheLogCountsNothingTwice(@TempDir Path before) throws IOException {
        long end = T0 + 2 * BLOCK;
        try (Tsdb db = open()) {
            fill(db, 3, T0, end);
        }
        copy(dir.resolve("wal"), before);
        try (Tsdb db = open()) {
            db.maintain();
            assertEquals(1, db.cuts());
        }
        BlockWriter.deleteTree(dir.resolve("wal"));
        copy(before, dir.resolve("wal"));                            // the old, long log is back
        try (Tsdb db = open()) {
            assertComplete(db, 3, T0, end);
        }
    }

    @Test
    void aCrashBetweenMergingAndDeletingTheSourcesCountsNothingTwice(@TempDir Path before) throws IOException {
        long end = T0 + 4 * BLOCK + BLOCK / 2 + STEP;
        StoreOptions noMerge = new StoreOptions(OPTIONS.block(), 0, OPTIONS.retention(), List.of(), 0, 1000, 1 << 20);
        try (Tsdb db = new Tsdb(dir, noMerge, CLOCK)) {
            fill(db, 3, T0, end);
            db.maintain();
            assertEquals(4, db.blocks().size());
        }
        copy(dir.resolve("blocks"), before);
        try (Tsdb db = open()) {
            db.maintain();
            assertTrue(db.compactions() >= 1);
        }
        copy(before, dir.resolve("blocks"));
        try (Tsdb db = open()) {
            assertComplete(db, 3, T0, end);
        }
    }

    @Test
    void aHalfWrittenBlockIsSweptAway() throws IOException {
        try (Tsdb db = open()) {
            fill(db, 1, T0, T0 + BLOCK);
        }
        Path half = Files.createDirectories(dir.resolve("blocks/raw-1-2.tmp"));
        Files.writeString(half.resolve("chunks"), "half");
        try (Tsdb db = open()) {
            assertFalse(Files.exists(half));
            assertComplete(db, 1, T0, T0 + BLOCK);
        }
    }

    @Test
    void aDamagedChunkFailsTheQueryInsteadOfDrawingAWrongGraph() throws IOException {
        try (Tsdb db = open()) {
            fill(db, 1, T0, T0 + 2 * BLOCK);
            db.maintain();
        }
        Path chunks = dir.resolve("blocks/raw-" + T0 + "-" + (T0 + BLOCK) + "/chunks");
        byte[] b = Files.readAllBytes(chunks);
        b[20] ^= 4;
        Files.write(chunks, b);
        try (Tsdb db = open()) {
            assertThrows(Block.CorruptBlockException.class, () -> all(db));
        }
    }

    @Test
    void repeatsAreHarmlessAndTheRestOfABadBatchIsKept() throws IOException {
        try (Tsdb db = open()) {
            Head.Batch b = new Head.Batch().add(series(0), T0 + 10, 1).add(series(1), T0 + 10, 2);
            db.append(b);
            db.append(b);
            assertEquals(2, b.count(Head.Outcome.DUPLICATE));
            Head.Batch mixed = new Head.Batch().add(series(0), T0 + 5, 9).add(series(0), T0 + 10, 7).add(series(1), T0 + 20, 3);
            db.append(mixed);
            assertEquals(2, mixed.count(Head.Outcome.OUT_OF_ORDER));
            assertEquals(1, mixed.count(Head.Outcome.STORED));
            assertEquals("[" + (T0 + 10) + "=2.0 " + (T0 + 20) + "=3.0]", all(db).get(series(1)).toString());
        }
    }

    @Test
    void atTheSeriesLimitOldSeriesGoOnAndNewOnesAreRefused() throws IOException {
        try (Tsdb db = new Tsdb(dir, OPTIONS.withMaxSeries(5), CLOCK)) {
            fill(db, 5, T0, T0 + 2 * STEP);
            Head.Batch b = new Head.Batch();
            for (int i = 0; i < 8; i++) b.add(series(i), T0 + 2 * STEP, value(i, T0 + 2 * STEP));
            db.append(b);
            assertEquals(3, b.count(Head.Outcome.SERIES_LIMIT));
            assertComplete(db, 5, T0, T0 + 3 * STEP);
        }
    }

    @Test
    void samplesForATimeThatIsAlreadyInABlockAreRefused() throws IOException {
        try (Tsdb db = open()) {
            fill(db, 1, T0, T0 + 2 * BLOCK);
            db.maintain();
            Head.Batch late = new Head.Batch().add(series(9), T0 + 5, 1);
            db.append(late);
            assertEquals(1, late.count(Head.Outcome.OUT_OF_BOUNDS));
        }
    }

    @Test
    void aSampleFromTheFutureIsRefused() throws IOException {
        try (Tsdb db = open()) {
            Head.Batch b = new Head.Batch().add(series(0), CLOCK.millis() + 3_600_000, 1);
            assertThrows(IllegalArgumentException.class, () -> db.append(b));
        }
    }

    @Test
    void aSeriesThatEndedLeavesTheHeadButNotTheHistory() throws IOException {
        try (Tsdb db = open()) {
            fill(db, 2, T0, T0 + 4 * STEP);
            for (long t = T0 + 4 * STEP; t < T0 + 2 * BLOCK; t += STEP) db.append(new Head.Batch().add(series(0), t, value(0, t)));
            db.maintain();
            assertEquals(1, db.head().seriesCount());
            assertEquals(4, all(db).get(series(1)).size());
            db.append(new Head.Batch().add(series(1), T0 + 2 * BLOCK, 5));      // and it may come back
            assertEquals(5, all(db).get(series(1)).size());
        }
    }

    @Test
    void aLongPauseMakesNoEmptyBlocks() throws IOException {
        try (Tsdb db = open()) {
            fill(db, 1, T0, T0 + BLOCK);
            fill(db, 1, T0 + 500 * BLOCK, T0 + 502 * BLOCK);
            db.maintain();
            assertEquals(2, db.cuts());
        }
    }

    @Test
    void oldRawBlocksGoAndTheCoarseCopyStays() throws IOException {
        StoreOptions shortLived = OPTIONS.withRetention(Duration.ofMillis(3 * BLOCK), 0);
        try (Tsdb db = new Tsdb(dir, shortLived, CLOCK)) {
            fill(db, 1, T0, T0 + 12 * BLOCK);
            db.maintain();
            long oldestRaw = db.blocks().stream().filter(b -> b.meta().resolution() == 0).mapToLong(b -> b.meta().minTime()).min().orElseThrow();
            assertTrue(oldestRaw > T0);
            Points p = all(db).get(series(0));                       // asked for raw, answered from the coarse copy where raw is gone
            assertTrue(p.time(0) < T0 + 60_000);
        }
    }

    @Test
    void aLimitInBytesRemovesTheOldestRawBlocks() throws IOException {
        try (Tsdb db = new Tsdb(dir, OPTIONS.withRetention(Duration.ofDays(15), 1), CLOCK)) {
            fill(db, 1, T0, T0 + 3 * BLOCK);
            db.maintain();
            assertTrue(db.blocks().stream().noneMatch(b -> b.meta().resolution() == 0));
        }
    }

    @Test
    void aQueryThatWouldLoadTooMuchIsStopped() throws IOException {
        try (Tsdb db = open()) {
            fill(db, 4, T0, T0 + BLOCK);
            assertThrows(Tsdb.TooManySamplesException.class,
                    () -> db.select(List.of(Matcher.eq(Labels.NAME, "m")), T0, T0 + BLOCK, Want.VALUES, 0, 100));
        }
    }

    @Test
    void readersNeverSeeAGapOrADoubleWhileBlocksAreCutAndMerged() throws Exception {
        try (Tsdb db = open()) {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread writer = Thread.ofPlatform().start(() -> {
                try {
                    fill(db, 5, T0, T0 + 30 * BLOCK);
                } catch (Throwable e) {
                    failure.set(e);
                }
            });
            Thread keeper = Thread.ofPlatform().start(() -> {
                try {
                    while (writer.isAlive()) db.maintain();
                } catch (Throwable e) {
                    failure.set(e);
                }
            });
            int looks = 0;
            while (writer.isAlive() && failure.get() == null) {
                Points p = all(db).get(series(4));
                if (p == null) continue;
                for (int k = 0; k < p.size(); k++) assertEquals(T0 + k * STEP, p.time(k), "a gap or a double at place " + k);
                looks++;
            }
            writer.join();
            keeper.join();
            assertNull(failure.get());
            assertTrue(looks > 5, "looks: " + looks);
            assertComplete(db, 5, T0, T0 + 30 * BLOCK);
        }
    }

    @Test
    void manyWritersAndAKillLeaveEveryAcceptedSample() throws Exception {
        Tsdb killed = open();
        Thread[] writers = new Thread[8];
        for (int w = 0; w < writers.length; w++) {
            int me = w;
            writers[w] = Thread.ofPlatform().start(() -> {
                try {
                    for (long t = T0; t < T0 + BLOCK; t += STEP) killed.append(new Head.Batch().add(series(me), t, value(me, t)));
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
        }
        for (Thread t : writers) t.join();
        try (Tsdb db = open()) {
            assertComplete(db, 8, T0, T0 + BLOCK);
        }
    }

    @Test
    void coarseCopiesGiveTheSameAnswersAsRawSamples() throws IOException {
        Random r = new Random(21);
        long end = T0 + 9 * BLOCK;
        try (Tsdb db = open()) {
            double counter = 0;
            for (long t = T0; t < end; t += STEP) {
                counter = r.nextInt(25) == 0 ? r.nextInt(5) : counter + r.nextInt(50);       // restarts often, also inside a window
                db.append(new Head.Batch().add(series(0), t, counter));
            }
            db.maintain();
            long to = T0 + 8 * BLOCK - 1;
            Points raw = pick(db, to, Want.VALUES, 0);
            assertEquals(sum(raw), sum(pick(db, to, Want.SUM, 60_000)), 1e-6);
            assertEquals(raw.size(), sum(pick(db, to, Want.COUNT, 60_000)), 0);
            assertEquals(increase(raw), increase(pick(db, to, Want.COUNTER, 60_000)), 1e-6);
            double min = Double.MAX_VALUE, max = 0;
            for (int i = 0; i < raw.size(); i++) {
                min = Math.min(min, raw.value(i));
                max = Math.max(max, raw.value(i));
            }
            Points lows = pick(db, to, Want.MIN, 60_000), highs = pick(db, to, Want.MAX, 60_000);
            double low = Double.MAX_VALUE, high = 0;
            for (int i = 0; i < lows.size(); i++) {
                low = Math.min(low, lows.value(i));
                high = Math.max(high, highs.value(i));
            }
            assertEquals(min, low);
            assertEquals(max, high);
            assertEquals(raw.size() / 4, lows.size());
        }
    }

    private static Points pick(Tsdb db, long to, Want want, long resolution) {
        return db.select(List.of(Matcher.eq(Labels.NAME, "m")), T0, to, want, resolution, Long.MAX_VALUE).get(series(0));
    }

    private static double sum(Points p) {
        double s = 0;
        for (int i = 0; i < p.size(); i++) s += p.value(i);
        return s;
    }

    private static double increase(Points p) {
        double s = 0;
        for (int i = 1; i < p.size(); i++) s += p.value(i) >= p.value(i - 1) ? p.value(i) - p.value(i - 1) : p.value(i);
        return s;
    }
}
