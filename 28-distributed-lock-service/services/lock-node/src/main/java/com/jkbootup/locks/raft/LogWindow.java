package com.jkbootup.locks.raft;

import java.util.ArrayList;
import java.util.List;

/** The part of the log that is still needed, in memory. The entry before the first one is remembered by index and term only. */
public final class LogWindow {
    private long base;
    private long baseTerm;
    private final ArrayList<Entry> entries = new ArrayList<>();

    public LogWindow() { }

    public LogWindow(long base, long baseTerm) {
        this.base = base;
        this.baseTerm = baseTerm;
    }

    public LogWindow copy() {
        LogWindow w = new LogWindow(base, baseTerm);
        w.entries.addAll(entries);
        return w;
    }

    public long base() {
        return base;
    }

    public long baseTerm() {
        return baseTerm;
    }

    public long lastIndex() {
        return base + entries.size();
    }

    public long lastTerm() {
        return termAt(lastIndex());
    }

    public boolean has(long index) {
        return index >= base && index <= lastIndex();
    }

    public long termAt(long index) {
        return index == base ? baseTerm : entry(index).term();
    }

    public Entry entry(long index) {
        if (index <= base || index > lastIndex()) throw new IllegalArgumentException("entry " + index + " is not in " + base + "+1.." + lastIndex());
        return entries.get((int) (index - base - 1));
    }

    /** At most {@code max} entries starting at {@code from}. A copy, because the log may change while the message waits to be sent. */
    public List<Entry> from(long from, int max) {
        int start = (int) (from - base - 1);
        return List.copyOf(entries.subList(start, Math.min(entries.size(), start + max)));
    }

    public void append(List<Entry> more) {
        long first = more.getFirst().index();
        if (first <= base || first > lastIndex() + 1) throw new IllegalArgumentException("entry " + first + " does not follow " + lastIndex());
        entries.subList((int) (first - base - 1), entries.size()).clear();
        entries.addAll(more);
    }

    public void dropUpTo(long index) {
        if (index <= base) return;
        long term = termAt(index);
        entries.subList(0, (int) (index - base)).clear();
        base = index;
        baseTerm = term;
    }

    public void reset(long index, long term) {
        entries.clear();
        base = index;
        baseTerm = term;
    }
}
