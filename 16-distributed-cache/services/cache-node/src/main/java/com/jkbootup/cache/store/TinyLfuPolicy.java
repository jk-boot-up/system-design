package com.jkbootup.cache.store;

/**
 * W-TinyLFU: a new entry has to prove that it is worth more than what it would push out.
 *
 * <p>Three lists. New entries start in a small <b>window</b> (1 %), so that a burst of a brand-new key is caught. What falls out of
 * the window is a candidate for the main area, and it gets in only if the sketch has seen it more often than the entry that would have
 * to go. The main area is split into <b>probation</b> (20 %) and <b>protected</b> (80 %): a second hit promotes an entry, and only
 * entries on probation can be thrown out. A scan over a million keys that are each asked for once therefore never gets past the window.
 */
final class TinyLfuPolicy implements EvictionPolicy {
    private final long capacity, windowCapacity, protectedCapacity;
    private final EntryList window = new EntryList(), probation = new EntryList(), protectedArea = new EntryList();
    private final FrequencySketch sketch;
    private Entry candidate;                 // the last entry that fell out of the window and has not been judged yet

    TinyLfuPolicy(long capacity, int expectedEntries) {
        this.capacity = capacity;
        this.windowCapacity = Math.max(1, capacity / 100);
        this.protectedCapacity = (capacity - windowCapacity) * 80 / 100;
        this.sketch = new FrequencySketch(expectedEntries);
    }

    @Override
    public void added(Entry e) {
        sketch.increment(e.hash);
        window.addFront(e);
    }

    @Override
    public void hit(Entry e) {
        sketch.increment(e.hash);
        if (e.list == probation) {
            probation.remove(e);
            if (candidate == e) candidate = null;
            protectedArea.addFront(e);
            shrinkProtected();
        } else {
            e.list.moveToFront(e);
        }
    }

    private void shrinkProtected() {
        while (protectedArea.weight > protectedCapacity) {
            Entry back = protectedArea.back();
            protectedArea.remove(back);
            probation.addFront(back);          // a second chance, not the exit
        }
    }

    @Override
    public void removed(Entry e) {
        if (candidate == e) candidate = null;
        e.list.remove(e);
    }

    @Override
    public void reweighed(Entry e, int newWeight) {
        e.list.weight += newWeight - e.weight;
        e.weight = newWeight;
        shrinkProtected();
    }

    @Override
    public Entry victim() {
        while (window.weight > windowCapacity) {
            candidate = window.back();
            window.remove(candidate);
            probation.addFront(candidate);
            if (window.weight + probation.weight + protectedArea.weight > capacity) break;      // judge one candidate at a time
        }
        if (window.weight + probation.weight + protectedArea.weight <= capacity) return null;
        Entry incumbent = probation.back();
        if (incumbent == null) incumbent = protectedArea.back();
        if (incumbent == null) return window.back();
        if (candidate == null || incumbent == candidate) return incumbent;
        // A tie goes to the entry that is already here: letting equals in would let a scan of new keys wash the area out.
        return sketch.estimate(candidate.hash) > sketch.estimate(incumbent.hash) ? incumbent : candidate;
    }

    int estimate(long hash) {
        return sketch.estimate(hash);
    }
}
