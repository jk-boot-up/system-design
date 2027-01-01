package com.jkbootup.ids.lease;

import java.util.Optional;

/** The shared memory of who may use which worker number up to which identifier time. Every method is one atomic, durable step. */
public interface LeaseStore {
    /** @param from end of the previous holder's window, so the new window starts where nothing has been used */
    record Lease(int worker, long epoch, long from, long until, long storeNow) {}

    record Renewal(long until, long storeNow) {}

    /** Takes the free number whose last window ended the longest time ago; empty if every number is in use. */
    Optional<Lease> acquire(String owner, long leaseMs);

    /** Moves the end of the window; never backwards. Empty if somebody else holds the number now. */
    Optional<Renewal> renew(int worker, long epoch, long leaseMs);

    /** Gives the unused rest of the window back. Does nothing if somebody else holds the number now. */
    void release(int worker, long epoch, long lastUsedMs);
}
