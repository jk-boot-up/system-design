package com.jkbootup.queue.broker;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/** Lets a fetch that found nothing sleep until one of its partitions has news. Raised before the wait begins, it is not lost. */
final class Signal {
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition raisedCondition = lock.newCondition();
    private boolean raised;

    void raise() {
        lock.lock();
        try {
            raised = true;
            raisedCondition.signal();
        } finally {
            lock.unlock();
        }
    }

    /** Waits until raised or until the time (System.nanoTime) has come, and lowers the signal. */
    void await(long deadlineNanos) throws InterruptedException {
        lock.lock();
        try {
            while (!raised) {
                long left = deadlineNanos - System.nanoTime();
                if (left <= 0) return;
                raisedCondition.await(left, TimeUnit.NANOSECONDS);
            }
            raised = false;
        } finally {
            lock.unlock();
        }
    }
}
