package com.jkbootup.scheduler.bench;

import com.jkbootup.scheduler.core.HierarchicalTimingWheel;
import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Nanoseconds per timer for the wheel, a binary heap, and the JDK's scheduled executor. Best of five rounds, one thread, fixed seed. */
public final class WheelBenchmark {
    private record Entry(long at, int id) {}

    public static void main(String[] args) {
        System.out.printf("%-10s %-22s %10s %10s %10s%n", "timers", "structure", "insert", "cancel", "expire");
        for (int n : new int[] {10_000, 100_000, 1_000_000}) {
            long[] at = new Random(18).longs(n, 1, 60_000).toArray();           // deadlines inside the minute that a node holds in memory
            report(n, "timing wheel", () -> wheel(at));
            report(n, "binary heap", () -> heap(at));
            if (n <= 100_000) report(n, "ScheduledThreadPool", () -> pool(at));
        }
    }

    private static void report(int n, String name, java.util.function.Supplier<long[]> run) {
        long[] best = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE};
        for (int i = 0; i < 5; i++) { long[] r = run.get(); for (int k = 0; k < 3; k++) best[k] = Math.min(best[k], r[k]); System.gc(); }
        System.out.printf("%-10d %-22s %7d ns %10s %10s%n", n, name, best[0] / n, best[1] < 0 ? "-" : best[1] / (n / 2) + " ns", best[2] < 0 ? "-" : best[2] / (n / 2) + " ns");
    }

    /** Insert all, cancel every other one, then let time pass tick by tick. */
    private static long[] wheel(long[] at) {
        var w = new HierarchicalTimingWheel<Integer>(10, 4, 0);
        List<HierarchicalTimingWheel.Timer<Integer>> h = new ArrayList<>(at.length);
        long a = System.nanoTime();
        for (int i = 0; i < at.length; i++) h.add(w.schedule(at[i], i));
        long b = System.nanoTime();
        for (int i = 0; i < at.length; i += 2) w.cancel(h.get(i));
        long c = System.nanoTime();
        int[] n = {0};
        for (long t = 0; t <= 60_010; t += 10) w.advanceTo(t, x -> n[0]++);
        long d = System.nanoTime();
        if (n[0] != at.length / 2) throw new AssertionError(n[0]);
        return new long[] {b - a, c - b, d - c};
    }

    /** A heap finds an entry to cancel only by looking at all of them, so the cancel is left out; half as many entries go in for the expiry. */
    private static long[] heap(long[] at) {
        PriorityQueue<Entry> q = new PriorityQueue<>((x, y) -> Long.compare(x.at(), y.at()));
        long a = System.nanoTime();
        for (int i = 0; i < at.length; i++) q.add(new Entry(at[i], i));
        long b = System.nanoTime();
        q.clear();
        for (int i = 1; i < at.length; i += 2) q.add(new Entry(at[i], i));
        long c = System.nanoTime();
        int n = 0;
        for (long t = 0; t <= 60_010; t += 10) while (!q.isEmpty() && q.peek().at() <= t) { q.poll(); n++; }
        long d = System.nanoTime();
        if (n != at.length / 2) throw new AssertionError(n);
        return new long[] {b - a, -1, d - c};
    }

    /** The executor keeps each task's place in its heap, so it can cancel in logarithmic time. Its expiry cannot be measured without waiting. */
    private static long[] pool(long[] at) {
        try (var p = new ScheduledThreadPoolExecutor(1)) {
            p.setRemoveOnCancelPolicy(true);
            List<ScheduledFuture<?>> h = new ArrayList<>(at.length);
            long a = System.nanoTime();
            for (long t : at) h.add(p.schedule(() -> { }, t + 3_600_000, TimeUnit.MILLISECONDS));
            long b = System.nanoTime();
            for (int i = 0; i < at.length; i += 2) h.get(i).cancel(false);
            long c = System.nanoTime();
            p.shutdownNow();
            return new long[] {b - a, c - b, -1};
        }
    }
}
