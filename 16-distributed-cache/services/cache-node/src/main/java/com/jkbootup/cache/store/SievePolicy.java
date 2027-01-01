package com.jkbootup.cache.store;

/**
 * SIEVE: a hit only sets a mark. A hand walks from the back to the front; it removes the mark from marked entries and throws out the
 * entry without one, and stays where it stopped. New entries that nobody asks for again are met by the hand early and go quickly.
 * Here as a yardstick: almost as simple as FIFO, and better than LRU on many traces.
 */
final class SievePolicy implements EvictionPolicy {
    private final long capacity;
    private final EntryList list = new EntryList();
    private Entry hand;

    SievePolicy(long capacity) {
        this.capacity = capacity;
    }

    @Override
    public void added(Entry e) {
        e.visited = false;
        list.addFront(e);
    }

    @Override
    public void hit(Entry e) {
        e.visited = true;
    }

    @Override
    public void removed(Entry e) {
        if (hand == e) hand = list.towardsFront(e);
        list.remove(e);
    }

    @Override
    public void reweighed(Entry e, int newWeight) {
        list.weight += newWeight - e.weight;
        e.weight = newWeight;
    }

    @Override
    public Entry victim() {
        if (list.weight <= capacity) return null;
        Entry e = hand == null ? list.back() : hand;
        while (e.visited) {
            e.visited = false;
            Entry next = list.towardsFront(e);
            e = next == null ? list.back() : next;
        }
        hand = e;                       // removed() moves it one step on
        return e;
    }
}
