package com.jkbootup.metrics.storage;

import com.jkbootup.metrics.index.LabelIndex;
import com.jkbootup.metrics.index.MemIndex;
import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Matcher;
import com.jkbootup.metrics.model.Points;
import com.jkbootup.metrics.wal.ByteIn;
import com.jkbootup.metrics.wal.ByteOut;
import com.jkbootup.metrics.wal.Wal;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The newest samples, in memory and in the write-ahead log.
 *
 * <p>All appends take one lock. That gives the log and the memory the same order without any further thought, and it is cheap: a
 * scrape of 500 samples holds it for a fraction of a millisecond, one record and one write call. The measured limit is in
 * {@code tests/performance/results.md}.
 */
public final class Head {
    private static final int SERIES = 1, SAMPLES = 2;

    /** Why a sample was not stored. Only {@code OUT_OF_ORDER}, {@code OUT_OF_BOUNDS} and {@code SERIES_LIMIT} are the sender's problem. */
    public enum Outcome { STORED, DUPLICATE, OUT_OF_ORDER, OUT_OF_BOUNDS, SERIES_LIMIT }

    /** One batch of samples, normally one scrape. The series of an entry is filled in on the first append and reused after that. */
    public static final class Batch {
        final List<Entry> entries = new ArrayList<>();

        public static final class Entry {
            public final Labels labels;
            public MemSeries series;
            long time;
            double value;
            Outcome outcome;

            Entry(Labels labels) {
                this.labels = labels;
            }

            public Outcome outcome() {
                return outcome;
            }
        }

        public Batch add(Labels labels, long time, double value) {
            return add(new Entry(labels), time, value);
        }

        /** Reuses an entry of an earlier scrape: no labels to parse, hash or look up. */
        public Batch add(Entry e, long time, double value) {
            e.time = time;
            e.value = value;
            entries.add(e);
            return this;
        }

        public Entry last() {
            return entries.getLast();
        }

        public int size() {
            return entries.size();
        }

        public int count(Outcome o) {
            int n = 0;
            for (Entry e : entries) if (e.outcome == o) n++;
            return n;
        }
    }

    final LongAdder stored = new LongAdder();
    final Map<Outcome, LongAdder> refused = new ConcurrentHashMap<>();

    private final Wal wal;
    private final int maxSeries;
    private final long span;
    private final ReentrantLock appendLock = new ReentrantLock();
    private final Map<Labels, MemSeries> byLabels = new ConcurrentHashMap<>();
    private final Map<Integer, MemSeries> byId = new ConcurrentHashMap<>();
    private volatile MemIndex index = new MemIndex();
    private int nextId = 1;
    /** Samples before this belong to a block on disk and are refused. */
    private volatile long floor = Long.MIN_VALUE;
    private volatile long minTime = Long.MAX_VALUE, maxTime = Long.MIN_VALUE;

    Head(Wal wal, int maxSeries, long span) {
        this.span = span;
        this.wal = wal;
        this.maxSeries = maxSeries;
    }

    /** Rebuilds the memory from the log. Samples before {@code floor} already are in a block. */
    Wal.Replay restore(long floor) throws IOException {
        this.floor = floor;
        Wal.Replay r = wal.replay(this::apply);
        dropEmpty(floor);
        return r;
    }

    private void apply(ByteIn in) {
        int type = in.u8();
        if (type == SERIES) {
            for (int n = in.intVar(); n > 0; n--) {
                int id = in.intVar();
                String[] pairs = new String[2 * in.intVar()];
                for (int i = 0; i < pairs.length; i++) pairs[i] = in.text();
                Labels l = Labels.of(pairs);
                // The checkpoint and the log after it may both name a series; the number is the same in both.
                if (!byId.containsKey(id)) register(new MemSeries(id, l, span));
                nextId = Math.max(nextId, id + 1);
            }
        } else if (type == SAMPLES) {
            int n = in.intVar();
            long base = in.i64();
            while (n-- > 0) {
                MemSeries s = byId.get(in.intVar());
                long t = base + in.zigzag();
                double v = Double.longBitsToDouble(in.i64());
                if (s != null && t >= floor && t > s.lastTime()) put(s, t, v);
            }
        } else throw new IllegalStateException("unknown log record type " + type);
    }

    private void register(MemSeries s) {
        byLabels.put(s.labels, s);
        byId.put(s.id, s);
        index.add(s.id, s.labels);                                   // last: whoever finds the number in the index also finds the series
    }

    private void put(MemSeries s, long t, double v) {
        s.append(t, v);
        if (t < minTime) minTime = t;
        if (t > maxTime) maxTime = t;
    }

    /**
     * Stores a batch: first in the log, then in memory. Bad samples are refused one by one and the rest is stored: one broken
     * series must not blind us to its target. Sending a batch again is harmless, every sample is then a DUPLICATE.
     */
    public void append(Batch batch) throws IOException {
        ByteOut newSeries = new ByteOut(), samples = new ByteOut();
        List<MemSeries> created = new ArrayList<>();
        appendLock.lock();
        try {
            int accepted = 0;
            long base = batch.entries.isEmpty() ? 0 : batch.entries.getFirst().time;
            for (Batch.Entry e : batch.entries) {
                e.outcome = resolve(e, created);
                if (e.outcome != Outcome.STORED) continue;
                samples.varint(e.series.id).zigzag(e.time - base).i64(Double.doubleToRawLongBits(e.value));
                accepted++;
            }
            if (!created.isEmpty()) {
                newSeries.u8(SERIES).varint(created.size());
                for (MemSeries s : created) writeSeries(newSeries, s);
            }
            try {
                if (!created.isEmpty()) wal.append(newSeries);
                if (accepted > 0) wal.append(new ByteOut().u8(SAMPLES).varint(accepted).i64(base).append(samples));
            } catch (IOException full) {
                for (MemSeries s : created) byLabels.remove(s.labels, s);
                for (Batch.Entry e : batch.entries) if (created.contains(e.series)) e.series = null;
                throw full;
            }
            for (MemSeries s : created) register(s);
            for (Batch.Entry e : batch.entries) {
                // A batch may name a series twice; the second sample is checked again now that the earlier one is in place.
                if (e.outcome == Outcome.STORED) {
                    if (e.time > e.series.lastTime()) put(e.series, e.time, e.value);
                    else e.outcome = Outcome.OUT_OF_ORDER;
                }
                if (e.outcome == Outcome.STORED) stored.increment();
                else refused.computeIfAbsent(e.outcome, o -> new LongAdder()).increment();
            }
        } finally {
            appendLock.unlock();
        }
    }

    private Outcome resolve(Batch.Entry e, List<MemSeries> created) {
        if (e.time < floor) return Outcome.OUT_OF_BOUNDS;
        MemSeries s = e.series;
        if (s == null || s.removed) {
            s = byLabels.get(e.labels);
            if (s == null) {
                // Known series go on being stored when the limit is reached: an explosion of labels must not stop the old graphs.
                if (byLabels.size() >= maxSeries) return Outcome.SERIES_LIMIT;
                s = new MemSeries(nextId++, e.labels, span);
                byLabels.put(e.labels, s);
                created.add(s);
            }
            e.series = s;
        }
        long last = s.lastTime();
        if (e.time > last) return Outcome.STORED;
        boolean same = e.time == last && Double.doubleToRawLongBits(s.lastValue()) == Double.doubleToRawLongBits(e.value);
        return same ? Outcome.DUPLICATE : Outcome.OUT_OF_ORDER;
    }

    private static void writeSeries(ByteOut out, MemSeries s) {
        out.varint(s.id).varint(s.labels.size());
        for (int i = 0; i < s.labels.size(); i++) out.text(s.labels.name(i)).text(s.labels.value(i));
    }

    /** From now on samples before {@code t} are refused. Called before a block is cut, so that nothing can arrive behind its back. */
    void raiseFloor(long t) {
        appendLock.lock();
        try {
            floor = Math.max(floor, t);
        } finally {
            appendLock.unlock();
        }
    }

    /** Forgets everything before {@code mint}, which is now in a block. */
    void truncate(long mint) {
        appendLock.lock();
        try {
            dropEmpty(mint);
        } finally {
            appendLock.unlock();
        }
    }

    private void dropEmpty(long mint) {
        boolean anyGone = false;
        long oldest = Long.MAX_VALUE;
        for (MemSeries s : byId.values()) {
            if (!s.truncate(mint)) {
                oldest = Math.min(oldest, s.minTime());
                continue;
            }
            s.removed = true;
            byId.remove(s.id);
            byLabels.remove(s.labels, s);
            anyGone = true;
        }
        if (anyGone) {                                               // rebuilding is simpler than deleting from every posting list
            MemIndex fresh = new MemIndex();
            byId.values().stream().sorted((a, b) -> Integer.compare(a.id, b.id)).forEach(s -> fresh.add(s.id, s.labels));
            index = fresh;
        }
        minTime = Math.max(oldest, mint);                            // the true minimum, so that a gap in the data makes no empty blocks
    }

    /**
     * Replaces old log files by a snapshot of the head. The lock is held only to start a new log file. Samples that arrive while
     * the snapshot is written may then be in both; replay meets them twice and skips the second.
     */
    void checkpoint() throws IOException {
        int upTo;
        appendLock.lock();
        try {
            upTo = wal.roll();
        } finally {
            appendLock.unlock();
        }
        Iterator<MemSeries> it = byId.values().iterator();
        wal.checkpoint(upTo, () -> new Iterator<>() {
            private ByteOut samples;

            @Override
            public boolean hasNext() {
                return samples != null || it.hasNext();
            }

            @Override
            public ByteOut next() {
                if (samples != null) {
                    ByteOut out = samples;
                    samples = null;
                    return out;
                }
                ByteOut names = new ByteOut(), values = new ByteOut();
                int series = 0, count = 0;
                long base = minTime;
                while (it.hasNext() && series < 1000) {
                    MemSeries s = it.next();
                    writeSeries(names, s);
                    series++;
                    Points p = new Points();
                    s.read(floor, Long.MAX_VALUE, p);
                    for (int i = 0; i < p.size(); i++, count++)
                        values.varint(s.id).zigzag(p.time(i) - base).i64(Double.doubleToRawLongBits(p.value(i)));
                }
                if (count > 0) samples = new ByteOut().u8(SAMPLES).varint(count).i64(base).append(values);
                return new ByteOut().u8(SERIES).varint(series).append(names);
            }
        });
    }

    void select(Collection<Matcher> matchers, long from, long to, SeriesSink sink) {
        for (int id : index.select(matchers)) {
            MemSeries s = byId.get(id);
            if (s != null) {
                Points into = sink.pointsOf(s.labels);
                s.read(from, to, into);
                sink.done(s.labels, into);
            }
        }
    }

    List<MemSeries> sortedSeries() {
        return byId.values().stream().sorted((a, b) -> a.labels.compareTo(b.labels)).toList();
    }

    public LabelIndex index() {
        return index;
    }

    public Map<String, Integer> seriesBy(String label) {
        return index.countsByValue(label);
    }

    public int seriesCount() {
        return byId.size();
    }

    public long chunkBytes() {
        long sum = 0;
        for (MemSeries s : byId.values()) sum += s.memoryBytes();
        return sum;
    }

    public long floor() {
        return floor;
    }

    public long minTime() {
        return minTime;
    }

    public long maxTime() {
        return maxTime;
    }

    public long storedCount() {
        return stored.sum();
    }

    public long refusedCount(Outcome o) {
        LongAdder a = refused.get(o);
        return a == null ? 0 : a.sum();
    }
}
