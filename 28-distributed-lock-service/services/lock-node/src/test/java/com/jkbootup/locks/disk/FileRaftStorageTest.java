package com.jkbootup.locks.disk;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jkbootup.locks.raft.Entry;
import com.jkbootup.locks.raft.Snapshot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

class FileRaftStorageTest {
    @TempDir
    Path dir;

    private FileRaftStorage open() {
        return new FileRaftStorage(dir, n -> { });
    }

    private static Entry e(long index, long term) {
        return new Entry(index, term, ("command " + index + " of term " + term).getBytes(StandardCharsets.UTF_8));
    }

    private static List<Long> terms(FileRaftStorage s) {
        List<Long> t = new ArrayList<>();
        for (long i = s.log().base() + 1; i <= s.log().lastIndex(); i++) t.add(s.log().termAt(i));
        return t;
    }

    @Test
    void remembersVoteAndEntriesAfterARestart() {
        try (FileRaftStorage s = open()) {
            s.saveVote(4, 2);
            s.append(List.of(e(1, 1), e(2, 4)));
            s.sync();
        }
        try (FileRaftStorage s = open()) {
            assertEquals(4, s.term());
            assertEquals(2, s.votedFor());
            assertEquals(List.of(1L, 4L), terms(s));
            assertArrayEquals(e(2, 4).command(), s.log().entry(2).command());
            assertEquals(2, s.syncedIndex());
        }
    }

    @Test
    void entriesWrittenAgainReplaceTheOldTail() {
        try (FileRaftStorage s = open()) {
            s.append(List.of(e(1, 1), e(2, 1), e(3, 1), e(4, 1)));
            s.sync();
            s.append(List.of(e(3, 2)));
            assertEquals(2, s.syncedIndex(), "the new entry 3 is not on disk yet");
            s.sync();
        }
        try (FileRaftStorage s = open()) {
            assertEquals(List.of(1L, 1L, 2L), terms(s));
        }
    }

    @Test
    void aHalfWrittenLastRecordIsDropped() throws IOException {
        try (FileRaftStorage s = open()) {
            s.append(List.of(e(1, 1), e(2, 1), e(3, 1)));
            s.sync();
        }
        Path log = dir.resolve("log");
        long full = Files.size(log);
        for (int cut = 1; cut <= 20; cut += 6) {
            try (RandomAccessFile f = new RandomAccessFile(log.toFile(), "rw")) {
                f.setLength(full - cut);
            }
            try (FileRaftStorage s = open()) {
                assertEquals(2, s.log().lastIndex());
                s.append(List.of(e(3, 1)));                         // and writing goes on behind the good part
                s.sync();
            }
            assertEquals(full, Files.size(log));
        }
    }

    @Test
    void damageInTheMiddleStopsTheNode() throws IOException {
        try (FileRaftStorage s = open()) {
            s.append(List.of(e(1, 1), e(2, 1), e(3, 1)));
            s.sync();
        }
        try (RandomAccessFile f = new RandomAccessFile(dir.resolve("log").toFile(), "rw")) {
            f.seek(24 + 8 + 20);
            f.write(0x55);
        }
        CorruptLogException x = assertThrows(CorruptLogException.class, this::open);
        assertTrue(x.getMessage().contains("more records behind it"));
    }

    @Test
    void aDamagedVoteStopsTheNode() throws IOException {
        try (FileRaftStorage s = open()) {
            s.saveVote(3, 1);
        }
        byte[] b = Files.readAllBytes(dir.resolve("vote"));
        b[7]++;
        Files.write(dir.resolve("vote"), b);
        assertThrows(CorruptLogException.class, this::open);
    }

    @Test
    void aSnapshotShortensTheLogButKeepsATail() throws IOException {
        long before;
        try (FileRaftStorage s = open()) {
            for (long i = 1; i <= 1000; i++) s.append(List.of(e(i, 1)));
            s.sync();
            before = Files.size(dir.resolve("log"));
            s.saveSnapshot(new Snapshot(1000, 1, "state".getBytes(StandardCharsets.UTF_8)), 900);
            s.append(List.of(e(1001, 2)));
            s.sync();
        }
        assertTrue(Files.size(dir.resolve("log")) < before / 5);
        try (FileRaftStorage s = open()) {
            assertEquals(900, s.log().base());
            assertEquals(1001, s.log().lastIndex());
            assertEquals("state", new String(s.snapshot().state(), StandardCharsets.UTF_8));
            assertThrows(IllegalArgumentException.class, () -> s.log().entry(900));
            assertEquals(1, s.log().termAt(900));
        }
    }

    @Test
    void aSnapshotFromTheLeaderReplacesALogThatDisagrees() {
        try (FileRaftStorage s = open()) {
            s.append(List.of(e(1, 1), e(2, 1), e(3, 1)));
            s.sync();
            s.installSnapshot(new Snapshot(2, 1, new byte[] {1}));
            assertEquals(3, s.log().lastIndex(), "the log agrees, so the entry behind the snapshot stays");
            s.installSnapshot(new Snapshot(3, 5, new byte[] {2}));
            assertEquals(3, s.log().base());
            assertEquals(5, s.log().lastTerm());
        }
        try (FileRaftStorage s = open()) {
            assertEquals(3, s.log().lastIndex());
            assertEquals(5, s.log().lastTerm());
        }
    }

    @Test
    void aCrashBetweenSnapshotAndLogIsRepaired() throws IOException {
        try (FileRaftStorage s = open()) {
            s.append(List.of(e(1, 1), e(2, 1)));
            s.sync();
        }
        byte[] oldLog = Files.readAllBytes(dir.resolve("log"));
        try (FileRaftStorage s = open()) {
            s.installSnapshot(new Snapshot(50, 3, new byte[] {9}));
        }
        Files.write(dir.resolve("log"), oldLog);                    // as if the process had died before the log was replaced
        try (FileRaftStorage s = open()) {
            assertEquals(50, s.log().base());
            assertEquals(3, s.log().lastTerm());
        }
    }

    @Test
    void twoNodesCannotShareADirectory() {
        try (FileRaftStorage s = open()) {
            assertThrows(IllegalStateException.class, this::open);
        }
    }

    /** Random work, cut off at a random byte: everything that was synced before the last write must still be there. */
    @Test
    void whatWasSyncedSurvivesATornWrite() throws IOException {
        Random random = new Random(5);
        for (int round = 0; round < 60; round++) {
            for (String f : List.of("log", "vote", "snapshot")) Files.deleteIfExists(dir.resolve(f));
            long synced = 0;
            long sizeAtSync;
            try (FileRaftStorage s = open()) {
                long term = 1;
                for (int i = 0; i < 30; i++) {
                    long from = Math.max(1, s.log().lastIndex() + 1 - (random.nextInt(4) == 0 ? random.nextInt(3) : 0));
                    if (from <= s.log().lastIndex()) term++;
                    List<Entry> batch = new ArrayList<>();
                    for (int k = 0; k <= random.nextInt(4); k++) batch.add(e(from + k, term));
                    s.append(batch);
                    s.sync();
                }
                synced = s.log().lastIndex();
                sizeAtSync = Files.size(dir.resolve("log"));
                s.append(List.of(e(synced + 1, term), e(synced + 2, term)));
            }
            long size = Files.size(dir.resolve("log"));
            try (RandomAccessFile f = new RandomAccessFile(dir.resolve("log").toFile(), "rw")) {
                f.setLength(sizeAtSync + random.nextLong(size - sizeAtSync));
            }
            try (FileRaftStorage s = open()) {
                assertTrue(s.log().lastIndex() >= synced, "lost entry " + synced);
            }
        }
    }
}
