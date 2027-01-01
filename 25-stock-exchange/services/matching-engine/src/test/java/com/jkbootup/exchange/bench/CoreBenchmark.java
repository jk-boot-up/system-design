package com.jkbootup.exchange.bench;

import com.jkbootup.exchange.core.CollectionsExchange;
import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Crc;
import com.jkbootup.exchange.core.EventSink;
import com.jkbootup.exchange.core.Flow;
import com.jkbootup.exchange.core.MatchingEngine;
import com.jkbootup.exchange.core.Rules;
import com.jkbootup.exchange.ops.LatencyHistogram;
import com.jkbootup.exchange.ring.MpscRing;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The core without disk and network: hand-written structures against the collections of the JDK, and one thread behind a ring against threads that
 * share a lock. Every run applies the same stream of one million commands; the first runs only warm up the compiler.
 */
public final class CoreBenchmark {
    private static final int N = 1_000_000, ACCOUNTS = 2_000, ROUNDS = 6;
    private static final long[] events = {0};
    private static final EventSink SINK = e -> events[0]++;

    private CoreBenchmark() {}

    interface Run {
        void once(Command[] c, LatencyHistogram h) throws Exception;
    }

    public static void main(String[] args) throws Exception {
        Flow flow = new Flow(2026, Rules.STANDARD);
        Command[] c = new Command[N];
        for (int i = 0; i < N; i++) c[i] = flow.next(ACCOUNTS);
        System.out.printf("%s, %d processors, %s%n%d commands, %d accounts, best of %d rounds after warm-up%n%n", System.getProperty("os.name") + " " + System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors(), Runtime.version(), N, ACCOUNTS, ROUNDS);
        System.out.printf("%-46s %12s %8s %8s %8s %8s %12s%n", "", "commands/s", "ns each", "p50", "p99", "p99.9", "bytes each");
        List<Variant> all = List.of(new Variant("flat arrays, one thread", (x, h) -> flat(x, null)),
                new Variant("JDK collections, one thread", (x, h) -> collections(x, null)),
                new Variant("flat arrays, ring, 1 writer + 1 engine thread", (x, h) -> ring(x, 1)),
                new Variant("flat arrays, ring, 4 writers + 1 engine thread", (x, h) -> ring(x, 4)),
                new Variant("flat arrays, one lock, 1 thread", (x, h) -> locked(x, 1)),
                new Variant("flat arrays, one lock, 4 threads", (x, h) -> locked(x, 4)),
                new Variant("flat arrays, each command timed", CoreBenchmark::flat),
                new Variant("JDK collections, each command timed", CoreBenchmark::collections));
        // Round after round through all variants, so that another program on the computer disturbs all of them alike.
        for (int r = 0; r < 2 + ROUNDS; r++) {
            for (int i = 0; i < all.size(); i++) all.get((i + r) % all.size()).round(c, r >= 2);      // and no variant always follows the same one
        }
        all.forEach(Variant::print);
    }

    private static final class Variant {
        final String name;
        final Run run;
        long best = Long.MAX_VALUE, p50, p99, p999, bytes = -1;

        Variant(String name, Run run) {
            this.name = name;
            this.run = run;
        }

        void round(Command[] c, boolean counts) throws Exception {
            LatencyHistogram h = new LatencyHistogram();
            System.gc();
            long t = System.nanoTime();
            run.once(c, h);
            t = System.nanoTime() - t;
            System.err.printf("%-46s %,8.0f ms%n", name, t / 1e6);
            if (!counts || t >= best) return;
            best = t;
            if (h.count() == 0) return;
            p50 = h.quantile(.5);
            p99 = h.quantile(.99);
            p999 = h.quantile(.999);
            bytes = hotBytes;
        }

        void print() {
            System.out.printf("%-46s %,12.0f %8.0f", name, N / (best / 1e9), (double) best / N);
            System.out.println(bytes < 0 ? "" : " %8d %8d %8d %12.1f".formatted(p50, p99, p999, (double) bytes / N));
        }
    }

    /** What the measuring thread allocated while it applied commands; the engine's own arrays are made before and do not count. */
    private static long hotBytes;

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
    }

    private static void flat(Command[] c, LatencyHistogram h) {
        MatchingEngine m = new MatchingEngine(Rules.STANDARD);
        long before = allocated();
        for (Command x : c) {
            long t = h == null ? 0 : System.nanoTime();
            m.apply(x, SINK);
            if (h != null) h.record(System.nanoTime() - t);
        }
        hotBytes = allocated() - before;
    }

    private static void collections(Command[] c, LatencyHistogram h) {
        CollectionsExchange m = new CollectionsExchange(Rules.STANDARD);
        Command copy = new Command();
        long before = allocated();
        for (Command x : c) {
            copy.copyFrom(x);
            long t = h == null ? 0 : System.nanoTime();
            m.apply(copy, null);
            if (h != null) h.record(System.nanoTime() - t);
        }
        hotBytes = allocated() - before;
    }

    /** With several writers the order on arrival differs from run to run, so each command is numbered again, as the real sequencer does. */
    private static void ring(Command[] c, int writers) throws Exception {
        MatchingEngine m = new MatchingEngine(Rules.STANDARD);
        MpscRing ring = new MpscRing(Command.BYTES, 1 << 14);
        List<Thread> threads = new ArrayList<>();
        for (int w = 0; w < writers; w++) {
            int first = w;
            threads.add(Thread.ofPlatform().start(() -> {
                ByteBuffer b = ring.view();
                Crc crc = new Crc();
                for (int i = first; i < N; i += writers) {
                    long t;
                    while ((t = ring.claim()) < 0) Thread.onSpinWait();
                    c[i].encode(b, ring.offset(t), crc);
                    ring.publish(t);
                }
            }));
        }
        ByteBuffer b = ring.view();
        Crc crc = new Crc();
        Command x = new Command();
        for (long seq = 1; seq <= N; ) {
            int at = ring.peek();
            if (at < 0) {
                Thread.onSpinWait();
                continue;
            }
            x.decode(b, at, crc);
            ring.release();
            x.seq = seq++;
            m.apply(x, SINK);
        }
        for (Thread t : threads) t.join();
    }

    private static void locked(Command[] c, int workers) throws Exception {
        MatchingEngine m = new MatchingEngine(Rules.STANDARD);
        ReentrantLock lock = new ReentrantLock();
        long[] seq = {0};
        List<Thread> threads = new ArrayList<>();
        for (int w = 0; w < workers; w++) {
            int first = w;
            threads.add(Thread.ofPlatform().start(() -> {
                Command x = new Command();
                for (int i = first; i < N; i += workers) {
                    x.copyFrom(c[i]);
                    lock.lock();
                    try {
                        x.seq = ++seq[0];
                        m.apply(x, SINK);
                    } finally {
                        lock.unlock();
                    }
                }
            }));
        }
        for (Thread t : threads) t.join();
    }
}
