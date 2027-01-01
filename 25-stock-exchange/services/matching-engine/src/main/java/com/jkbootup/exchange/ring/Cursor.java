package com.jkbootup.exchange.ring;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/**
 * A counter that one thread writes and others read. The unused fields keep it alone on its cache line: if the reader's and the writer's counter shared
 * a line, every step of one would take the line away from the other's core ("false sharing").
 */
class CursorPadding {
    long p1, p2, p3, p4, p5, p6, p7;
}

class CursorValue extends CursorPadding {
    volatile long value;
}

public final class Cursor extends CursorValue {
    long q1, q2, q3, q4, q5, q6, q7;
    private static final VarHandle VALUE;

    static {
        try {
            VALUE = MethodHandles.lookup().findVarHandle(CursorValue.class, "value", long.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public Cursor(long start) {
        value = start;
    }

    /** Everything the writer did before {@link #set} is visible after this. */
    public long get() {
        return (long) VALUE.getAcquire(this);
    }

    public void set(long v) {
        VALUE.setRelease(this, v);
    }

    public boolean advance(long from, long to) {
        return VALUE.compareAndSet(this, from, to);
    }
}
