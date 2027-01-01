package com.jkbootup.cache.store;

/** A doubly linked list of entries that knows its total weight. Front = most recent, back = the next to go. */
final class EntryList {
    private final Entry head = new Entry(null, 0);      // a sentinel, so no operation has a special case for the ends
    long weight;
    int size;

    EntryList() {
        head.prev = head.next = head;
    }

    void addFront(Entry e) {
        e.next = head.next;
        e.prev = head;
        head.next.prev = e;
        head.next = e;
        e.list = this;
        weight += e.weight;
        size++;
    }

    void remove(Entry e) {
        e.prev.next = e.next;
        e.next.prev = e.prev;
        e.prev = e.next = null;
        e.list = null;
        weight -= e.weight;
        size--;
    }

    void moveToFront(Entry e) {
        remove(e);
        addFront(e);
    }

    Entry back() {
        return head.prev == head ? null : head.prev;
    }

    /** The neighbour towards the front, or null at the front. */
    Entry towardsFront(Entry e) {
        return e.prev == head ? null : e.prev;
    }
}
