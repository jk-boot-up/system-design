package com.jkbootup.scheduler.node;

import java.time.Duration;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Lets claim requests wait until there may be work. A thousand idle workers wait here and cost the database one small question per probe interval, not a
 * thousand.
 */
public final class ReadySignal {
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private long version;
    private int waiting;
    private boolean closed;

    public long version() {
        lock.lock();
        try { return version; } finally { lock.unlock(); }
    }

    public void signal() {
        lock.lock();
        try { version++; changed.signalAll(); } finally { lock.unlock(); }
    }

    /** Waits for a signal after {@code seen}. Read the version before looking for work; then a signal in between is not lost. */
    public boolean await(long seen, Duration limit) throws InterruptedException {
        long nanos = limit.toNanos();
        lock.lock();
        try {
            waiting++;
            while (version == seen && !closed) {
                if (nanos <= 0) return false;
                nanos = changed.awaitNanos(nanos);
            }
            return true;
        } finally {
            waiting--;
            lock.unlock();
        }
    }

    /** The node is stopping: let everybody go, and let nobody wait again. */
    public void close() {
        lock.lock();
        try { closed = true; changed.signalAll(); } finally { lock.unlock(); }
    }

    public boolean closed() {
        lock.lock();
        try { return closed; } finally { lock.unlock(); }
    }

    public int waiting() {
        lock.lock();
        try { return waiting; } finally { lock.unlock(); }
    }

}
