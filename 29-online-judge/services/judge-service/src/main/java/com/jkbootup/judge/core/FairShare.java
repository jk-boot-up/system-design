package com.jkbootup.judge.core;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;

/**
 * Start-time fair queueing. Every person is a flow with an own virtual clock. A task gets the tag
 * <pre>start = max(clock of the queue, finish tag of the flow);   finish = start + cost / weight</pre>
 * and the task with the smallest start tag runs next. Somebody with 200 tasks spreads them far into the virtual future, so a newcomer with one task
 * lands near the present and overtakes 199 of them. Nobody starves: tags only grow, so every waiting task becomes the smallest one day.
 *
 * <p>This class is the model that the tests examine. In production the same two lines run inside PostgreSQL (see QueueStore), where the flow's row is
 * the lock and the partial index on the tag is the heap.
 */
public final class FairShare<T> {
    /** Contest work counts for less than practice work of the same size, so it is served four times as often. */
    public static final double CONTEST = 4, PRACTICE = 1, REJUDGE = 0.5;

    public record Entry<T>(T task, double start, long order) { }

    private final Map<String, Double> finishTags = new HashMap<>();
    private final PriorityQueue<Entry<T>> waiting = new PriorityQueue<>(Comparator.<Entry<T>>comparingDouble(Entry::start).thenComparingLong(Entry::order));
    private double clock;
    private long order;

    public double add(String flow, T task, double cost, double weight) {
        if (!(cost > 0) || !(weight > 0)) throw new IllegalArgumentException("cost and weight must be above zero");
        double start = Math.max(clock, finishTags.getOrDefault(flow, 0.0));
        finishTags.put(flow, start + cost / weight);
        waiting.add(new Entry<>(task, start, order++));
        return start;
    }

    public Optional<T> next() {
        Entry<T> e = waiting.poll();
        if (e == null) return Optional.empty();
        clock = Math.max(clock, e.start());
        return Optional.of(e.task());
    }

    public int size() { return waiting.size(); }
}
