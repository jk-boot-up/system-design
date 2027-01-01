package com.jkbootup.locks.node;

import com.jkbootup.locks.table.LockEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The latest events of this node, for watchers. Every node applies the same log, so every node can serve watches and the leader is left alone. The
 * memory is bounded: who falls behind further than that is told so and reads the present state instead.
 */
public final class EventHub {
    /** @param gap true if events between the asked number and the first one here are gone */
    public record Batch(boolean gap, List<LockEvent> events, long last) { }

    private final int capacity;
    private final ArrayDeque<LockEvent> recent = new ArrayDeque<>();
    private long last;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition more = lock.newCondition();

    public EventHub(int capacity) {
        this.capacity = capacity;
    }

    public void publish(LockEvent e) {
        lock.lock();
        try {
            if (recent.size() == capacity) recent.poll();
            recent.add(e);
            last = e.number();
            more.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /** The table jumped to a snapshot: what happened in between was never seen here. */
    public void reset(long lastEvent) {
        lock.lock();
        try {
            recent.clear();
            last = lastEvent;
            more.signalAll();
        } finally {
            lock.unlock();
        }
    }

    public long last() {
        lock.lock();
        try {
            return last;
        } finally {
            lock.unlock();
        }
    }

    /** Waits up to {@code maxWaitMs} for events after {@code number}. */
    public Batch after(long number, long maxWaitMs) throws InterruptedException {
        long left = TimeUnit.MILLISECONDS.toNanos(maxWaitMs);
        lock.lock();
        try {
            while (last <= number && left > 0) left = more.awaitNanos(left);
            if (last <= number) return new Batch(false, List.of(), number);
            boolean gap = recent.isEmpty() || recent.peek().number() > number + 1;
            List<LockEvent> found = new ArrayList<>();
            for (LockEvent e : recent) if (e.number() > number) found.add(e);
            return new Batch(gap, found, last);
        } finally {
            lock.unlock();
        }
    }
}
