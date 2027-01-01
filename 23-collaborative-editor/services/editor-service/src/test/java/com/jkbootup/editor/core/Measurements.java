package com.jkbootup.editor.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Not a test of anything: prints the numbers for the documents. Run with {@code ./gradlew measure}. */
@Tag("measure")
class Measurements {
    private static final String LETTERS = "etaoin shrdlu etaoin cmfwyp vbgkjq ";

    private record Session(List<Update> updates, Replica result) { }

    /** Writes like a person: words at one place, corrections with the backspace key, now and then a jump to another place. */
    private static Session write(int keys, int writers, long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        Replica replica = new Replica();
        List<LocalEditor> editors = new ArrayList<>();
        int[] cursor = new int[writers];
        for (int i = 0; i < writers; i++) editors.add(new LocalEditor(replica, i + 1, () -> 0));
        List<Update> updates = new ArrayList<>(keys);
        int who = 0;
        for (int i = 0; i < keys; i++) {
            if (r.nextInt(20) == 0) who = r.nextInt(writers);
            int length = replica.doc().length();
            if (r.nextInt(60) == 0) cursor[who] = r.nextInt(length + 1);
            int at = Math.min(cursor[who], length);
            if (at > 0 && r.nextInt(100) < 14) {
                updates.add(editors.get(who).erase(at - 1, 1));
                cursor[who] = at - 1;
            } else {
                updates.add(editors.get(who).type(at, LETTERS.substring(r.nextInt(LETTERS.length())).substring(0, 1)));
                cursor[who] = at + 1;
            }
        }
        return new Session(updates, replica);
    }

    @Test
    void print() {
        write(50_000, 3, 1);        // let the compiler warm up
        System.out.printf("%-10s %9s %9s %8s %9s %11s %11s %11s %10s %10s%n", "keys", "text", "tombst.", "blocks", "ns/key", "log bytes", "snapshot", "text bytes", "encode ms", "decode ms");
        for (int keys : new int[] {10_000, 100_000, 300_000}) {
            Session s = write(keys, 3, 7);
            long best = Long.MAX_VALUE;
            for (int round = 0; round < 5; round++) {
                Replica fresh = new Replica();
                long t = System.nanoTime();
                for (Update u : s.updates) fresh.receive(u);
                best = Math.min(best, System.nanoTime() - t);
            }
            long log = s.updates.stream().mapToLong(u -> Codec.encode(u).length).sum();
            byte[] snapshot = null;
            long encode = Long.MAX_VALUE;
            long decode = Long.MAX_VALUE;
            for (int round = 0; round < 10; round++) {
                long t = System.nanoTime();
                snapshot = Codec.encode(s.result);
                encode = Math.min(encode, System.nanoTime() - t);
                t = System.nanoTime();
                Codec.decodeReplica(snapshot);
                decode = Math.min(decode, System.nanoTime() - t);
            }
            SequenceDoc doc = s.result.doc();
            System.out.printf("%-10d %9d %9d %8d %9d %11d %11d %11d %10.2f %10.2f%n", keys, doc.length(), doc.tombstones(), doc.blockCount(), best / keys, log,
                    snapshot.length, doc.text().getBytes(StandardCharsets.UTF_8).length, encode / 1e6, decode / 1e6);
        }
        memory();
    }

    private static void memory() {
        Session s = write(300_000, 3, 7);
        byte[] snapshot = Codec.encode(s.result);
        s = null;
        long before = used();
        Replica[] copies = new Replica[10];
        for (int i = 0; i < copies.length; i++) copies[i] = Codec.decodeReplica(snapshot);
        long each = (used() - before) / copies.length;
        System.out.printf("heap of the document with 300000 key presses: %d KB for %d characters%n", each / 1024, copies[0].doc().length());
    }

    private static long used() {
        for (int i = 0; i < 4; i++) System.gc();
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }
}
