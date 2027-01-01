package com.jkbootup.cache.store;

/**
 * Decides which entry leaves when the memory is full. The segment that owns it calls every method under its lock, so implementations
 * need no locks of their own.
 */
interface EvictionPolicy {
    void added(Entry e);

    void hit(Entry e);

    void removed(Entry e);

    /** The weight of an entry changed in place, because its value was replaced. */
    void reweighed(Entry e, int newWeight);

    /** The entry to throw out now, or null when everything fits. Called again until it returns null. */
    Entry victim();

    enum Kind {
        FIFO, LRU, SIEVE, TINY_LFU;

        EvictionPolicy create(long capacity, int expectedEntries) {
            return switch (this) {
                case FIFO -> new QueuePolicy(capacity, false);
                case LRU -> new QueuePolicy(capacity, true);
                case SIEVE -> new SievePolicy(capacity);
                case TINY_LFU -> new TinyLfuPolicy(capacity, expectedEntries);
            };
        }
    }
}
