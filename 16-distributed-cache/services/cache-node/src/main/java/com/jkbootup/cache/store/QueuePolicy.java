package com.jkbootup.cache.store;

/** One list. With move-on-hit it is LRU (the longest unused leaves), without it is FIFO (the oldest leaves). */
final class QueuePolicy implements EvictionPolicy {
    private final long capacity;
    private final boolean moveOnHit;
    private final EntryList list = new EntryList();

    QueuePolicy(long capacity, boolean moveOnHit) {
        this.capacity = capacity;
        this.moveOnHit = moveOnHit;
    }

    @Override
    public void added(Entry e) {
        list.addFront(e);
    }

    @Override
    public void hit(Entry e) {
        if (moveOnHit) list.moveToFront(e);
    }

    @Override
    public void removed(Entry e) {
        list.remove(e);
    }

    @Override
    public void reweighed(Entry e, int newWeight) {
        list.weight += newWeight - e.weight;
        e.weight = newWeight;
    }

    @Override
    public Entry victim() {
        return list.weight > capacity ? list.back() : null;
    }
}
