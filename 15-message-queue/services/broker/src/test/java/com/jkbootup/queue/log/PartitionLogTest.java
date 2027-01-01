package com.jkbootup.queue.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.queue.record.Batch;
import com.jkbootup.queue.record.BatchBuilder;
import com.jkbootup.queue.record.Compression;
import com.jkbootup.queue.record.CorruptBatchException;
import com.jkbootup.queue.record.Message;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PartitionLogTest {
    private static final LogConfig SMALL = LogConfig.DEFAULT.withSegmentBytes(4096);

    @TempDir Path dir;
    private final ManualClock clock = new ManualClock();

    private PartitionLog open() { return open(SMALL); }

    private PartitionLog open(LogConfig c) { return PartitionLog.open(dir, c, clock); }

    private ByteBuffer batch(int messages, String text) { return batch(messages, text, -1, 0); }

    private ByteBuffer batch(int messages, String text, long producer, int sequence) {
        var b = new BatchBuilder(64);
        for (int i = 0; i < messages; i++) b.add(clock.now, null, (text + i).getBytes());
        return b.build(Compression.NONE, producer, sequence);
    }

    private static List<Message> read(PartitionLog log, long offset, int maxBytes, long upTo) {
        try (LogSlice s = log.read(offset, maxBytes, upTo)) {
            return Batch.all(s.toBuffer()).stream().flatMap(b -> b.messages().stream()).filter(m -> m.offset() >= offset).toList();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static List<String> all(PartitionLog log) {
        var out = new ArrayList<String>();
        for (long at = log.start(); at < log.end(); ) {
            var got = read(log, at, 1000, Long.MAX_VALUE);
            if (got.isEmpty()) break;
            got.forEach(m -> out.add(m.offset() + "=" + m.valueText()));
            at = got.getLast().offset() + 1;
        }
        return out;
    }

    @Test
    void everyOffsetCanBeReadFromEveryPlaceAcrossManySegments() {
        var random = new Random(42);
        var log = open(new LogConfig(4096, 1 << 30, -1, -1, 256, false));
        var expected = new ArrayList<String>();
        for (int i = 0; i < 300; i++) {
            int n = 1 + random.nextInt(8);
            for (int k = 0; k < n; k++) expected.add("m" + i + "/" + k);
            assertEquals(expected.size() - n, log.appendAsLeader(batch(n, "m" + i + "/"), 1).baseOffset());
        }
        assertTrue(log.segmentCount() > 5);
        for (int offset = 0; offset < expected.size(); offset++) {
            var got = read(log, offset, 1 + random.nextInt(3000), Long.MAX_VALUE);
            assertFalse(got.isEmpty(), "at least one batch, however small the limit");
            for (int i = 0; i < got.size(); i++) assertEquals(expected.get(offset + i), got.get(i).valueText());
        }
        assertTrue(read(log, log.end(), 100, Long.MAX_VALUE).isEmpty());
        assertThrows(OffsetOutOfRangeException.class, () -> log.read(log.end() + 1, 100, Long.MAX_VALUE));
        log.close();
    }

    @Test
    void aReaderNeverGetsMoreThanItsLimitAllows() {
        var log = open();
        for (int i = 0; i < 100; i++) log.appendAsLeader(batch(5, "v"), 1);
        for (long limit = 0; limit <= 500; limit += 5) {
            long seen = 0;
            for (long at = 0; ; ) {
                var got = read(log, at, 700, limit);
                if (got.isEmpty()) break;
                at = got.getLast().offset() + 1;
                seen = at;
            }
            assertEquals(limit, seen);
        }
        log.close();
    }

    @Test
    void aTornTailIsCutAtEveryPossiblePlace() throws IOException {
        var log = open();
        for (int i = 0; i < 3; i++) log.appendAsLeader(batch(2, "keep" + i), 1);
        long whole = Files.size(Segment.path(dir, 0));
        log.appendAsLeader(batch(2, "torn"), 1);
        log.close();
        byte[] full = Files.readAllBytes(Segment.path(dir, 0));
        for (int length = (int) whole; length < full.length; length++) {
            Files.write(Segment.path(dir, 0), java.util.Arrays.copyOf(full, length));
            var again = open();
            assertEquals(6, again.end(), "cut at " + length);
            assertEquals(length - whole, again.recovery().bytesCut());
            assertEquals(6, again.appendAsLeader(batch(1, "next"), 1).baseOffset());       // and it can be written again
            again.close();
        }
    }

    @Test
    void zerosAndDamageBehindTheLastGoodBatchAreCut() throws IOException {
        var log = open();
        log.appendAsLeader(batch(2, "good"), 1);
        int end = (int) log.sizeInBytes();
        log.appendAsLeader(batch(2, "bad"), 1);
        log.appendAsLeader(batch(2, "behind the bad one"), 1);
        log.close();
        try (var f = FileChannel.open(Segment.path(dir, 0), StandardOpenOption.WRITE)) {
            f.write(ByteBuffer.wrap(new byte[]{1}), end + 70);
            f.write(ByteBuffer.allocate(500), f.size());
        }
        var again = open();
        assertEquals(List.of("0=good0", "1=good1"), all(again));
        again.close();
    }

    @Test
    void onlyTheLastSegmentIsScannedAfterACrash() {
        var log = open();
        for (int i = 0; i < 200; i++) log.appendAsLeader(batch(3, "x" + i), 1);
        int segments = log.segmentCount();
        var before = all(log);
        log.abandon();
        var again = open();
        assertEquals(1, again.recovery().segmentsScanned());
        assertEquals(segments - 1, again.recovery().segmentsTrusted());
        assertEquals(before, all(again));
        again.close();
    }

    @Test
    void aLostOrDamagedIndexIsBuiltAgain() throws IOException {
        var log = open();
        for (int i = 0; i < 200; i++) log.appendAsLeader(batch(3, "x" + i), 1);
        var before = all(log);
        log.close();
        List<Path> indexes;
        try (var files = Files.list(dir)) {
            indexes = files.filter(p -> p.toString().endsWith(".index")).sorted().toList();
        }
        Files.delete(indexes.get(0));
        byte[] bytes = Files.readAllBytes(indexes.get(1));
        bytes[3] ^= 1;
        Files.write(indexes.get(1), bytes);
        var again = open();
        assertEquals(3, again.recovery().segmentsScanned());
        assertEquals(before, all(again));
        again.close();
        assertEquals(1, reopened().recovery().segmentsScanned(), "the repair is lasting");
    }

    private PartitionLog reopened() {
        var log = open();
        log.close();
        return log;
    }

    @Test
    void theSameBatchTwiceGetsTheSameOffsetAlsoAfterARestart() {
        var log = open();
        log.appendAsLeader(batch(4, "other"), 1);
        assertEquals(4, log.appendAsLeader(batch(3, "a", 77, 0), 1).baseOffset());
        var again = log.appendAsLeader(batch(3, "a", 77, 0), 1);
        assertTrue(again.duplicate());
        assertEquals(4, again.baseOffset());
        for (int i = 0; i < 200; i++) log.appendAsLeader(batch(3, "filler" + i), 1);       // pushes it into a closed segment
        log.abandon();

        var restarted = open();
        assertTrue(restarted.recovery().segmentsTrusted() > 0);
        assertEquals(4, restarted.appendAsLeader(batch(3, "a", 77, 0), 1).baseOffset());
        assertEquals(607, restarted.appendAsLeader(batch(1, "b", 77, 3), 1).baseOffset());
        restarted.close();
    }

    @Test
    void aGapInTheSequenceIsRefusedAndLeavesNoTrace() {
        var log = open();
        log.appendAsLeader(batch(3, "a", 77, 0), 1);
        assertThrows(PartitionLog.OutOfOrderSequenceException.class, () -> log.appendAsLeader(batch(1, "c", 77, 5), 1));
        assertEquals(3, log.end());
        log.close();
    }

    @Test
    void sequencesWrapAroundToZero() {
        var log = open();
        log.appendAsLeader(batch(3, "a", 5, Integer.MAX_VALUE - 2), 1);
        assertFalse(log.appendAsLeader(batch(2, "b", 5, 0), 1).duplicate());
        assertTrue(log.appendAsLeader(batch(2, "b", 5, 0), 1).duplicate());
        log.close();
    }

    @Test
    void aDamagedBatchIsRefusedBeforeItIsWritten() {
        var log = open();
        ByteBuffer bad = batch(2, "x");
        bad.put(bad.limit() - 1, (byte) 0);
        assertThrows(CorruptBatchException.class, () -> log.appendAsLeader(bad, 1));
        assertEquals(0, log.sizeInBytes());
        log.close();
    }

    @Test
    void retentionByAgeDeletesWholeOldSegmentsAndKeepsWhatIsNotCommitted() {
        var log = open(SMALL.withRetention(60_000, -1));
        for (int i = 0; i < 100; i++) log.appendAsLeader(batch(3, "old" + i), 1);
        clock.now += 61_000;
        log.appendAsLeader(batch(3, "new"), 1);
        assertEquals(0, log.applyRetention(0), "nothing is committed");
        long limit = log.describe().get(2).baseOffset();
        assertEquals(2, log.applyRetention(limit));
        assertEquals(limit, log.start());
        log.applyRetention(log.end());
        assertEquals(1, log.segmentCount());
        assertEquals("new2", all(log).getLast().split("=")[1]);
        assertThrows(OffsetOutOfRangeException.class, () -> log.read(0, 100, Long.MAX_VALUE));
        log.close();
    }

    @Test
    void retentionBySizeKeepsTheNewestSegments() {
        var log = open(SMALL.withRetention(-1, 10_000));
        for (int i = 0; i < 400; i++) log.appendAsLeader(batch(3, "x" + i), 1);
        log.applyRetention(log.end());
        assertTrue(log.sizeInBytes() <= 10_000 && log.sizeInBytes() > 5_000, "holds " + log.sizeInBytes());
        assertEquals(1200, log.end());
        log.close();
    }

    @Test
    void aFetchInProgressSurvivesTheDeletionOfItsFile() throws IOException {
        var log = open(SMALL.withRetention(-1, 0));
        for (int i = 0; i < 100; i++) log.appendAsLeader(batch(3, "x" + i), 1);
        LogSlice slice = log.read(0, 2000, Long.MAX_VALUE);
        log.applyRetention(log.end());
        assertTrue(log.start() > 0);
        assertEquals("x00", Batch.all(slice.toBuffer()).getFirst().messages().getFirst().valueText());
        slice.close();
        assertThrows(java.nio.channels.ClosedChannelException.class, slice::toBuffer);
        log.close();
    }

    @Test
    void compactionKeepsTheNewestValueOfEveryKeyAtItsOldOffset() {
        var random = new Random(3);
        var log = open(SMALL.compacted());
        Map<String, String> newest = new HashMap<>();
        for (int i = 0; i < 2000; i++) {
            String key = "k" + random.nextInt(30), value = "v" + i;
            long offset = log.appendAsLeader(new BatchBuilder(64).add(clock.now, key.getBytes(), value.getBytes()).build(Compression.NONE, -1, 0), 1).baseOffset();
            newest.put(key, offset + "=" + value);
            if (i % 700 == 699) assertTrue(log.compact(log.end()) > 0);
        }
        log.compact(log.end());
        long end = log.end();
        assertTrue(log.sizeInBytes() < 10_000, "2,000 messages are now " + log.sizeInBytes() + " bytes");
        assertEquals(newest, lastValues(log));
        log.abandon();
        var again = open(SMALL.compacted());
        assertEquals(newest, lastValues(again));
        assertEquals(end, again.end());
        again.close();
    }

    private static Map<String, String> lastValues(PartitionLog log) {
        Map<String, String> out = new HashMap<>();
        log.forEach(b -> b.messages().forEach(m -> out.put(m.keyText(), m.offset() + "=" + m.valueText())));
        return out;
    }

    @Test
    void compactionDoesNotUseMessagesThatMayStillBeCutOff() {
        var log = open(SMALL.compacted());
        log.appendAsLeader(new BatchBuilder(64).add(1, "k".getBytes(), "committed".getBytes()).build(Compression.NONE, -1, 0), 1);
        for (int i = 0; i < 100; i++) log.appendAsLeader(new BatchBuilder(64).add(1, ("f" + i).getBytes(), new byte[30]).build(Compression.NONE, -1, 0), 1);
        log.appendAsLeader(new BatchBuilder(64).add(1, "k".getBytes(), "not committed".getBytes()).build(Compression.NONE, -1, 0), 1);
        log.compact(101);
        assertEquals("committed", read(log, 0, 10, Long.MAX_VALUE).getFirst().valueText());
        log.close();
    }

    @Test
    void leftoversOfAnInterruptedCompactionAreRemoved() throws IOException {
        var log = open();
        for (int i = 0; i < 200; i++) log.appendAsLeader(batch(3, "x" + i), 1);
        var before = all(log);
        long second = log.describe().get(1).baseOffset(), third = log.describe().get(2).baseOffset();
        log.close();
        // The crash came after the merged file replaced the first segment, before the second one was deleted.
        byte[] a = Files.readAllBytes(Segment.path(dir, 0)), b = Files.readAllBytes(Segment.path(dir, second));
        Files.write(Segment.path(dir, 0), ByteBuffer.allocate(a.length + b.length).put(a).put(b).array());
        Files.delete(dir.resolve("%020d.index".formatted(0)));
        Files.write(dir.resolve("%020d.cleaned".formatted(third)), new byte[10]);
        var again = open();
        assertEquals(before, all(again));
        assertFalse(Files.exists(Segment.path(dir, second)));
        again.close();
    }

    @Test
    void truncationCutsAtABatchBorderAndForgetsLaterEpochsAndProducers() {
        var log = open();
        for (int i = 0; i < 150; i++) log.appendAsLeader(batch(2, "e1-" + i, 9, i * 2), 1);
        for (int i = 0; i < 50; i++) log.appendAsLeader(batch(2, "e4-" + i), 4);
        assertEquals(new PartitionLog.EpochEnd(1, 300), log.endOfEpoch(3));
        assertEquals(new PartitionLog.EpochEnd(4, 400), log.endOfEpoch(4));
        log.truncateTo(200);
        assertEquals(200, log.end());
        assertEquals(1, log.latestEpoch());
        assertFalse(log.appendAsLeader(batch(2, "again", 9, 200), 5).duplicate(), "the producer continues where the log now ends");
        assertEquals(200, log.endOfEpoch(1).endOffset());
        log.abandon();
        var again = open();
        assertEquals(202, again.end());
        assertEquals("200=again0", all(again).get(200));
        again.close();
    }

    @Test
    void aFollowerCopiesByteForByteAndRefusesToGoBack() throws IOException {
        var leader = open();
        var follower = PartitionLog.open(dir.resolve("copy"), SMALL, clock);
        for (int i = 0; i < 120; i++) leader.appendAsLeader(batch(1 + i % 4, "x" + i), 1 + i / 50);
        while (follower.end() < leader.end()) try (LogSlice s = leader.read(follower.end(), 900, Long.MAX_VALUE)) {
            follower.appendAsFollower(s.toBuffer());
        }
        assertEquals(all(leader), all(follower));
        assertEquals(leader.latestEpoch(), follower.latestEpoch());
        ByteBuffer old = leader.read(0, 100, Long.MAX_VALUE).toBuffer();
        assertThrows(IllegalStateException.class, () -> follower.appendAsFollower(old));
        leader.close();
        follower.close();
    }

    @Test
    void anOffsetIsFoundByTime() {
        var log = open();
        long begin = clock.now;
        for (int i = 0; i < 300; i++) {
            log.appendAsLeader(batch(2, "x"), 1);
            clock.now += 10;
        }
        assertEquals(0, log.offsetForTime(begin - 5));
        for (int i = 1; i < 300; i += 13) assertEquals(i * 2, log.offsetForTime(begin + i * 10 - 3));
        assertEquals(600, log.offsetForTime(clock.now));
        log.close();
    }

    @Test
    void readersWorkWhileTheWriterAppendsAndRetentionDeletes() throws InterruptedException {
        var log = open(SMALL.withRetention(-1, 20_000));
        var done = new AtomicBoolean();
        var failure = new AtomicReference<Throwable>();
        var readers = new ArrayList<Thread>();
        for (int r = 0; r < 4; r++) readers.add(Thread.ofPlatform().start(() -> {
            long at = 0;
            try {
                while (!done.get() || at < log.end()) {
                    List<Message> got;
                    try {
                        got = read(log, at, 3000, Long.MAX_VALUE);
                    } catch (OffsetOutOfRangeException e) {
                        at = log.start();
                        continue;
                    }
                    for (Message m : got) {
                        assertEquals("v" + m.offset(), m.valueText());
                        at = m.offset() + 1;
                    }
                }
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            }
        }));
        for (int i = 0; i < 20_000; i++) {
            log.appendAsLeader(new BatchBuilder(64).add(1, null, ("v" + i).getBytes()).build(Compression.NONE, -1, 0), 1);
            if (i % 50 == 0) log.applyRetention(log.end());
        }
        done.set(true);
        for (Thread t : readers) t.join();
        if (failure.get() != null) throw new AssertionError(failure.get());
        log.close();
    }

    @Test
    void waitingThreadsShareOneFlush() throws InterruptedException {
        var log = open(LogConfig.DEFAULT);
        var threads = new ArrayList<Thread>();
        for (int t = 0; t < 8; t++) threads.add(Thread.ofPlatform().start(() -> {
            for (int i = 0; i < 20; i++) {
                long next = log.appendAsLeader(batch(1, "x"), 1).lastOffset() + 1;
                log.flushTo(next);
                assertTrue(log.flushed() >= next);
            }
        }));
        for (Thread t : threads) t.join();
        assertEquals(160, log.flushed());
        log.close();
    }
}
