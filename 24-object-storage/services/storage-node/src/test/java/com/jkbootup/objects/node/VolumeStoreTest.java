package com.jkbootup.objects.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Timeout(60)
class VolumeStoreTest {
    @TempDir Path dir;

    private VolumeStore open(long volumeBytes) throws IOException { return new VolumeStore(dir, volumeBytes, 1L << 30); }

    private static byte[] bytes(Random r, int n) { byte[] b = new byte[n]; r.nextBytes(b); return b; }

    private static boolean put(VolumeStore s, ShardKey k, byte[] d) throws IOException { return s.put(k, d, 0, d.length, RecordHeader.crc(d, 0, d.length), false); }

    private static ShardKey key(Random r) { return new ShardKey(new UUID(r.nextLong(), r.nextLong()), r.nextInt(5), r.nextInt(6)); }

    private void flip(ShardKey k, VolumeStore s, int at) throws IOException {
        var loc = s.locate(k);
        try (var ch = FileChannel.open(loc.volume().path, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            ByteBuffer b = ByteBuffer.allocate(1);
            ch.read(b, loc.offset() + at);
            b.put(0, (byte) (b.get(0) ^ 0x10)).rewind();
            ch.write(b, loc.offset() + at);
        }
    }

    @Test
    void returnsWhatWasStoredAlsoAfterARestart() throws IOException {
        Random r = new Random(1);
        Map<ShardKey, byte[]> all = new HashMap<>();
        try (var s = open(20_000)) {
            for (int i = 0; i < 100; i++) { var k = key(r); var d = bytes(r, r.nextInt(3000)); all.put(k, d); assertThat(put(s, k, d)).isTrue(); }
            assertThat(s.stats().volumes()).isGreaterThan(3);
        }
        try (var s = open(20_000)) {
            for (var e : all.entrySet()) assertThat(s.read(e.getKey())).isEqualTo(e.getValue());
            assertThat(s.stats().shards()).isEqualTo(100);
        }
    }

    @Test
    void sendingTheSameShardAgainIsHarmlessAndOtherContentIsRefused() throws IOException {
        try (var s = open(1 << 20)) {
            var k = key(new Random(2));
            assertThat(put(s, k, new byte[] {1, 2})).isTrue();
            long size = s.stats().bytes();
            assertThat(put(s, k, new byte[] {1, 2})).isFalse();
            assertThat(s.stats().bytes()).isEqualTo(size);
            assertThatThrownBy(() -> put(s, k, new byte[] {9, 9})).isInstanceOf(VolumeStore.Conflict.class);
            assertThat(s.read(k)).containsExactly(1, 2);
        }
    }

    @Test
    void refusesBytesThatWereDamagedOnTheWay() throws IOException {
        try (var s = open(1 << 20)) {
            assertThatThrownBy(() -> s.put(key(new Random(3)), new byte[] {1}, 0, 1, 12345, false)).isInstanceOf(VolumeStore.BadUpload.class);
            assertThat(s.stats().shards()).isZero();
        }
    }

    @Test
    void aFlippedBitIsReportedAndNeverReturned() throws Exception {
        Random r = new Random(4);
        try (var s = open(1 << 20)) {
            var good = key(r); var bad = key(r);
            put(s, good, bytes(r, 500)); put(s, bad, bytes(r, 500));
            flip(bad, s, RecordHeader.SIZE + 77);
            var scrub = s.scrub(1L << 40);
            assertThat(scrub).isEqualTo(new VolumeStore.ScrubResult(2, 500, 1));
            assertThat(s.corruptShards()).containsExactly(bad);
            assertThatThrownBy(() -> s.read(bad)).isInstanceOf(VolumeStore.Corrupt.class);
            byte[] repaired = bytes(r, 500);
            s.put(bad, repaired, 0, 500, RecordHeader.crc(repaired, 0, 500), true);
            assertThat(s.corruptShards()).isEmpty();
            assertThat(s.read(bad)).isEqualTo(repaired);
        }
        try (var s = open(1 << 20)) { assertThat(s.stats().deadBytes()).isEqualTo(RecordHeader.sizeOnDisk(500)); }
    }

    @Test
    void aDamagedHeaderCostsOneRecordAndNotTheRestOfTheVolume() throws Exception {
        Random r = new Random(5);
        List<ShardKey> keys = new ArrayList<>();
        try (var s = open(1 << 20)) {
            for (int i = 0; i < 10; i++) { keys.add(key(r)); put(s, keys.get(i), bytes(r, 333)); }
            flip(keys.get(4), s, 30);              // inside the length field
        }
        try (var s = open(1 << 20)) {
            assertThat(s.stats().shards()).isEqualTo(9);
            assertThatThrownBy(() -> s.read(keys.get(4))).isInstanceOf(VolumeStore.NotFound.class);
            for (int i = 0; i < 10; i++) if (i != 4) assertThat(s.read(keys.get(i))).hasSize(333);
        }
    }

    /** Cuts the file at every kind of place inside the last record, as a power cut would. */
    @ParameterizedTest
    @ValueSource(ints = {1, 20, 47, 48, 49, 300, 1047})
    void aTornLastWriteDisappearsAndEverythingBeforeItStays(int keep) throws IOException {
        Random r = new Random(6);
        var a = key(r); var b = key(r); var c = key(r);
        Path file;
        long start;
        try (var s = open(1 << 20)) {
            put(s, a, bytes(r, 700)); put(s, b, bytes(r, 1000));
            start = s.locate(b).offset();
            file = s.locate(b).volume().path;
        }
        try (var ch = FileChannel.open(file, StandardOpenOption.WRITE)) { ch.truncate(start + keep); }
        try (var s = open(1 << 20)) {
            assertThat(s.read(a)).hasSize(700);
            assertThatThrownBy(() -> s.read(b)).isInstanceOf(VolumeStore.NotFound.class);
            assertThat(Files.size(file)).isEqualTo(start);
            put(s, c, bytes(r, 10));               // the log goes on right after the good part
        }
        try (var s = open(1 << 20)) { assertThat(s.read(c)).hasSize(10); }
    }

    @Test
    void aHeaderThatReachedTheDiskWithoutItsDataIsDropped() throws IOException {
        Random r = new Random(7);
        var a = key(r); var b = key(r);
        try (var s = open(1 << 20)) {
            put(s, a, bytes(r, 100)); put(s, b, bytes(r, 4096));
            var at = s.locate(b);
            try (var ch = FileChannel.open(at.volume().path, StandardOpenOption.WRITE)) { ch.write(ByteBuffer.allocate(2048), at.offset() + RecordHeader.SIZE + 1000); }
        }
        try (var s = open(1 << 20)) { assertThat(s.keys(null, 10)).containsExactly(a); }
    }

    @Test
    void compactionGivesSpaceBackAndKeepsEveryLiveShard() throws IOException {
        Random r = new Random(8);
        Map<ShardKey, byte[]> live = new HashMap<>();
        try (var s = open(50_000)) {
            List<ShardKey> gone = new ArrayList<>();
            for (int i = 0; i < 300; i++) {
                var k = key(r); var d = bytes(r, 1000);
                put(s, k, d);
                if (i % 4 == 0) live.put(k, d); else gone.add(k);
            }
            s.delete(gone);
            long before = s.stats().bytes();
            assertThat(s.compact(0.5)).isNotEmpty();
            assertThat(s.stats().bytes()).isLessThan(before / 2);
            for (var e : live.entrySet()) assertThat(s.read(e.getKey())).isEqualTo(e.getValue());
        }
        try (var s = open(50_000)) {
            assertThat(s.stats().shards()).isEqualTo(live.size());
            for (var e : live.entrySet()) assertThat(s.read(e.getKey())).isEqualTo(e.getValue());
        }
    }

    /** The trap of log-structured stores: the tombstone is thrown away while an older file still holds the record it kills. */
    @Test
    void aTombstoneStaysWhileAnOlderVolumeStillHoldsTheRecord() throws IOException {
        Random r = new Random(9);
        var victim = key(r);
        List<ShardKey> fill = new ArrayList<>();
        try (var s = open(10_000)) {
            put(s, victim, bytes(r, 100));
            for (int i = 0; i < 9; i++) put(s, key(r), bytes(r, 1000));           // volume 1: almost all live, so below the ratio
            for (int i = 0; i < 9; i++) { fill.add(key(r)); put(s, fill.get(i), bytes(r, 1000)); }
            s.delete(List.of(victim));
            s.delete(fill);
            for (int i = 0; i < 12; i++) put(s, key(r), bytes(r, 1000));          // closes the volume with the tombstones
            assertThat(s.compact(0.5)).isNotEmpty();
            assertThat(s.stats().tombstoneBytes()).isGreaterThan(0);
        }
        try (var s = open(10_000)) {
            assertThatThrownBy(() -> s.read(victim)).isInstanceOf(VolumeStore.NotFound.class);
            s.compact(0.0001);                                                    // now volume 1 is cleaned too ...
            s.compact(0.0001);
            assertThat(s.stats().tombstoneBytes()).isZero();                      // ... and the tombstones may go
        }
        try (var s = open(10_000)) { assertThatThrownBy(() -> s.read(victim)).isInstanceOf(VolumeStore.NotFound.class); }
    }

    @Test
    void anUnfinishedCompactionIsForgottenAtStart() throws IOException {
        var k = key(new Random(10));
        try (var s = open(1 << 20)) { put(s, k, new byte[] {7}); }
        Files.write(dir.resolve("volume-000001.dat.compact"), new byte[] {1, 2, 3});
        try (var s = open(1 << 20)) { assertThat(s.read(k)).containsExactly(7); }
        assertThat(dir.resolve("volume-000001.dat.compact")).doesNotExist();
    }

    /** Random puts, repairs, deletes, compactions and restarts, compared with a plain map after every restart. */
    @ParameterizedTest
    @ValueSource(longs = {11, 12, 13, 14, 15, 16})
    void behavesLikeAMapWhateverHappens(long seed) throws IOException {
        Random r = new Random(seed);
        Map<ShardKey, byte[]> model = new HashMap<>();
        List<ShardKey> known = new ArrayList<>();
        VolumeStore s = open(8_000);
        for (int i = 0; i < 1500; i++) {
            int dice = r.nextInt(100);
            if (dice < 45 || known.isEmpty()) {
                var k = key(r); var d = bytes(r, r.nextInt(900));
                put(s, k, d); model.put(k, d); known.add(k);
            } else if (dice < 55) {
                var k = known.get(r.nextInt(known.size())); var d = bytes(r, r.nextInt(900));      // may bring a deleted key back
                s.put(k, d, 0, d.length, RecordHeader.crc(d, 0, d.length), true); model.put(k, d);
            } else if (dice < 90) {
                var k = known.get(r.nextInt(known.size()));
                s.delete(List.of(k)); model.remove(k);
            } else if (dice < 97) {
                s.compact(r.nextDouble());
            } else {
                s.close();
                s = open(8_000);
                assertThat(s.stats().shards()).isEqualTo(model.size());
                for (var e : model.entrySet()) assertThat(s.read(e.getKey())).isEqualTo(e.getValue());
            }
        }
        s.close();
    }

    @Test
    void readersNeverSeeAWrongByteWhileCompactionMovesShards() throws Exception {
        Random r = new Random(17);
        Map<ShardKey, byte[]> live = new HashMap<>();
        try (var s = open(30_000); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 60; i++) { var k = key(r); var d = bytes(r, 800); put(s, k, d); live.put(k, d); }
            var stop = new AtomicBoolean();
            List<Callable<Integer>> readers = new ArrayList<>();
            for (int t = 0; t < 4; t++) readers.add(() -> {
                int n = 0;
                while (!stop.get()) for (var e : live.entrySet()) { assertThat(s.read(e.getKey())).isEqualTo(e.getValue()); n++; }
                return n;
            });
            var running = readers.stream().map(pool::submit).toList();
            for (int round = 0; round < 40; round++) {
                List<ShardKey> junk = new ArrayList<>();
                for (int i = 0; i < 40; i++) { junk.add(key(r)); put(s, junk.get(i), bytes(r, 800)); }
                s.delete(junk);
                s.compact(0.1);
            }
            stop.set(true);
            for (var f : running) assertThat(f.get()).isPositive();
            assertThat(s.stats().reclaimed()).isPositive();
        }
    }

    @Test
    void manyWritersShareTheirDiskSyncs() throws Exception {
        try (var s = open(1 << 24); var pool = Executors.newFixedThreadPool(16)) {
            List<Callable<Boolean>> work = new ArrayList<>();
            for (int t = 0; t < 16; t++) {
                Random r = new Random(100 + t);
                work.add(() -> { for (int i = 0; i < 40; i++) put(s, key(r), bytes(r, 2000)); return true; });
            }
            for (var f : pool.invokeAll(work)) assertThat(f.get()).isTrue();
            assertThat(s.stats().shards()).isEqualTo(640);
            assertThat(s.stats().syncs()).isLessThan(640);
        }
    }

    @Test
    void aFullNodeRefusesAndStillReads() throws IOException {
        try (var s = new VolumeStore(dir, 10_000, 5_000)) {
            Random r = new Random(18);
            var k = key(r);
            put(s, k, bytes(r, 3000));
            assertThatThrownBy(() -> put(s, key(r), bytes(r, 3000))).isInstanceOf(VolumeStore.Full.class);
            assertThat(s.read(k)).hasSize(3000);
        }
    }

    @Test
    void deletingABlobTakesAllItsShardsAndNoOthers() throws IOException {
        try (var s = open(1 << 20)) {
            var a = new UUID(1, 1); var b = new UUID(1, 2);
            for (int i = 0; i < 4; i++) { put(s, new ShardKey(a, i, i), new byte[] {1}); put(s, new ShardKey(b, i, i), new byte[] {2}); }
            assertThat(s.deleteBlob(a)).isEqualTo(4);
            assertThat(s.deleteBlob(a)).isZero();
            assertThat(s.keys(null, 100)).hasSize(4).allMatch(k -> k.blob().equals(b));
            assertThat(s.keys(new ShardKey(b, 1, 1), 100)).hasSize(2);
        }
    }
}
