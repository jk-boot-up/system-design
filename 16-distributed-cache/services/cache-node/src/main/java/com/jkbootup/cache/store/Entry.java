package com.jkbootup.cache.store;

/**
 * One cached value together with the links of the lists it is in. The links live in the entry itself, so moving it to the front of a
 * list or out of a timer slot costs a few pointer writes and no allocation.
 */
final class Entry {
    final String key;
    final long hash;
    byte[] value;
    long version;
    long expiresAt;                 // milliseconds of the injected clock; Long.MAX_VALUE = never
    int weight;

    // eviction list
    Entry prev, next;
    EntryList list;
    boolean visited;                // SIEVE only

    // timer slot
    Entry timerPrev, timerNext;
    int timerSlot = -1;

    Entry(String key, long hash) {
        this.key = key;
        this.hash = hash;
    }
}
