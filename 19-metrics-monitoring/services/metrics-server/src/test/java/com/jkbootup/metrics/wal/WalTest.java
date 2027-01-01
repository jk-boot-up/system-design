package com.jkbootup.metrics.wal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WalTest {
    @TempDir
    Path dir;

    private static List<String> replay(Wal w) throws IOException {
        List<String> out = new ArrayList<>();
        w.replay(in -> out.add(in.text()));
        return out;
    }

    private void write(String... texts) throws IOException {
        try (Wal w = new Wal(dir, 1 << 20)) {
            replay(w);
            for (String t : texts) w.append(new ByteOut().text(t));
        }
    }

    private Path newest() throws IOException {
        try (var s = Files.list(dir)) {
            return s.filter(p -> p.toString().endsWith(".wal")).sorted().toList().getLast();
        }
    }

    @Test
    void recordsComeBackInOrderAcrossRestartsAndFiles() throws IOException {
        write("a", "b");
        write("c");
        try (Wal w = new Wal(dir, 20)) {                             // tiny files, so that every record starts a new one
            replay(w);
            for (int i = 0; i < 5; i++) w.append(new ByteOut().text("a record of some length " + i));
        }
        try (Wal w = new Wal(dir, 1 << 20)) {
            List<String> all = replay(w);
            assertEquals(8, all.size());
            assertEquals(List.of("a", "b", "c"), all.subList(0, 3));
            assertEquals("a record of some length 4", all.getLast());
        }
    }

    @Test
    void aFileCutAtAnyByteKeepsEveryCompleteRecord() throws IOException {
        write("first", "second", "third");
        Path f = newest();
        byte[] whole = Files.readAllBytes(f);
        int[] ends = {8 + 6, 8 + 6 + 8 + 7, whole.length};
        for (int cut = 0; cut <= whole.length; cut++) {
            Files.write(f, java.util.Arrays.copyOf(whole, cut));
            int complete = 0;
            for (int e : ends) if (cut >= e) complete++;
            try (Wal w = new Wal(dir, 1 << 20)) {
                assertEquals(complete, replay(w).size(), "cut at " + cut);
            }
            Files.delete(newest());                                  // the fresh file that opening made
        }
    }

    @Test
    void aFlippedBitEndsTheLogThereAndSetsLaterFilesAside() throws IOException {
        write("one", "two");
        Path damaged = newest();
        write("three");
        byte[] b = Files.readAllBytes(damaged);
        b[b.length - 1] ^= 1;                                        // the last letter of "two"
        Files.write(damaged, b);
        try (Wal w = new Wal(dir, 1 << 20)) {
            List<String> all = new ArrayList<>();
            Wal.Replay r = w.replay(in -> all.add(in.text()));
            assertEquals(List.of("one"), all);
            assertTrue(r.droppedBytes() > 0);
        }
        try (var s = Files.list(dir)) {
            assertTrue(s.anyMatch(p -> p.toString().endsWith(".damaged")), "kept for a person to look at");
        }
        write("four");
        try (Wal w = new Wal(dir, 1 << 20)) {
            assertEquals(List.of("one", "four"), replay(w));
        }
    }

    @Test
    void aCheckpointReplacesOlderFiles() throws IOException {
        try (Wal w = new Wal(dir, 1 << 20)) {
            replay(w);
            w.append(new ByteOut().text("old"));
            int upTo = w.roll();
            w.append(new ByteOut().text("new"));
            w.checkpoint(upTo, List.of(new ByteOut().text("summary of old")));
        }
        try (Wal w = new Wal(dir, 1 << 20)) {
            assertEquals(List.of("summary of old", "new"), replay(w));
        }
    }

    @Test
    void anUnfinishedCheckpointIsIgnoredAndRemoved() throws IOException {
        write("kept");
        Path half = Files.writeString(dir.resolve("00000001.checkpoint.tmp"), "half a file");
        try (Wal w = new Wal(dir, 1 << 20)) {
            assertEquals(List.of("kept"), replay(w));
        }
        assertFalse(Files.exists(half));
    }

    @Test
    void logFilesLeftBehindAfterACheckpointAreNotReadTwice() throws IOException {
        write("old");
        Path log = newest();
        byte[] content = Files.readAllBytes(log);
        try (Wal w = new Wal(dir, 1 << 20)) {
            replay(w);
            w.checkpoint(w.roll(), List.of(new ByteOut().text("old")));
        }
        Files.write(log, content);                                   // as if the process had died before the delete
        try (Wal w = new Wal(dir, 1 << 20)) {
            assertEquals(List.of("old"), replay(w));
        }
    }

    @Test
    void numbersOfEverySizeSurvive() {
        long[] v = {0, 1, -1, 127, 128, -128, Long.MAX_VALUE, Long.MIN_VALUE};
        ByteOut out = new ByteOut();
        for (long x : v) out.zigzag(x).i64(x);
        ByteIn in = new ByteIn(java.nio.ByteBuffer.wrap(out.array(), 0, out.size()));
        for (long x : v) {
            assertEquals(x, in.zigzag());
            assertEquals(x, in.i64());
        }
    }
}
