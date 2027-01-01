package com.jkbootup.metrics.storage;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Matcher;
import com.jkbootup.metrics.model.Points;
import com.jkbootup.metrics.model.Stale;
import com.jkbootup.metrics.wal.Wal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Stream;

/**
 * The time-series store: a head for the newest samples, blocks for the rest, and the maintenance that moves data from one to the
 * other. It starts no threads; whoever owns it calls {@link #sync} and {@link #maintain} on a timer, and tests call them by hand.
 */
public final class Tsdb implements AutoCloseable {
    /** A sample from the far future would make the store believe that all older data is out of date. */
    private static final long MAX_FUTURE_MS = 10 * 60_000;

    /** More samples than one query may load. */
    public static final class TooManySamplesException extends RuntimeException {
        TooManySamplesException(long limit) {
            super("the query touches more than " + limit + " samples; ask for a shorter range, fewer series or a larger step");
        }
    }

    private final Path blocksDir;
    private final StoreOptions options;
    private final Clock clock;
    private final Wal wal;
    private final Head head;
    private final Wal.Replay replay;
    /**
     * Readers hold it while they collect samples, not while they compute. The writer side swaps blocks: in one short step a block
     * becomes visible and the head forgets the same samples, so a query never sees them twice or not at all.
     */
    private final ReentrantReadWriteLock view = new ReentrantReadWriteLock();
    private List<Block> blocks = new ArrayList<>();
    private long headFrom = Long.MIN_VALUE;
    private volatile int compactions, cuts;

    public Tsdb(Path dir, StoreOptions options, Clock clock) throws IOException {
        this.options = options;
        this.clock = clock;
        this.blocksDir = Files.createDirectories(dir.resolve("blocks"));
        openBlocks();
        this.wal = new Wal(dir.resolve("wal"), options.walSegmentBytes());
        this.head = new Head(wal, options.maxSeries(), options.block().toMillis());
        this.replay = head.restore(headFrom);
    }

    private void openBlocks() throws IOException {
        List<Path> dirs;
        try (Stream<Path> s = Files.list(blocksDir)) {
            dirs = s.toList();
        }
        Set<String> merged = new HashSet<>();
        for (Path d : dirs) {
            if (d.toString().endsWith(".tmp")) BlockWriter.deleteTree(d);                       // a block that was never finished
            else blocks.add(new Block(d));
        }
        for (Block b : blocks) merged.addAll(b.meta().parents());
        for (Block b : List.copyOf(blocks)) {
            if (!merged.contains(b.meta().name())) continue;
            blocks.remove(b);                                        // its samples are in the merged block; the crash came before the delete
            BlockWriter.deleteTree(b.dir);
        }
        sortBlocks();
        for (Block b : blocks) headFrom = Math.max(headFrom, b.meta().maxTime());
    }

    private void sortBlocks() {
        blocks.sort(Comparator.comparingLong((Block b) -> b.meta().resolution()).thenComparingLong(b -> b.meta().minTime()));
    }

    public Wal.Replay replay() {
        return replay;
    }

    public Head head() {
        return head;
    }

    public void append(Head.Batch batch) throws IOException {
        long limit = clock.millis() + MAX_FUTURE_MS;
        for (Head.Batch.Entry e : batch.entries) if (e.time > limit) throw new IllegalArgumentException("a sample lies in the future: " + e.time);
        head.append(batch);
    }

    public void sync() throws IOException {
        wal.sync();
    }

    // ---------------------------------------------------------------- reading

    private record Slice(Block block, long from, long to) {
    }

    /**
     * All samples of the matching series in {@code [from, to]}, by labels. {@code maxResolution} is the coarsest window the caller
     * can use; 0 asks for raw samples. Coarse blocks are taken where they exist, finer ones fill the rest, and where the raw samples
     * have expired a coarser block than asked for is still better than a hole.
     */
    public TreeMap<Labels, Points> select(Collection<Matcher> matchers, long from, long to, Want want, long maxResolution, long maxSamples) {
        Map<Labels, Points> found = new HashMap<>();
        final class Sink implements SeriesSink {
            private long total;
            private int before;
            /** Raw samples each count as one; a coarse block brings its counts along. */
            boolean ones;

            @Override
            public Points pointsOf(Labels labels) {
                Points p = found.computeIfAbsent(labels, l -> new Points());
                before = p.size();
                return p;
            }

            @Override
            public void done(Labels labels, Points points) {
                if (ones) for (int i = before; i < points.size(); i++) if (!Stale.is(points.value(i))) points.set(i, 1);
                total += points.size() - before;
                if (total > maxSamples) throw new TooManySamplesException(maxSamples);
            }
        }
        Sink sink = new Sink();
        view.readLock().lock();
        try {
            for (Slice s : plan(from, Math.min(to, headFrom == Long.MIN_VALUE ? Long.MIN_VALUE : headFrom - 1), maxResolution)) {
                sink.ones = want == Want.COUNT && s.block.meta().resolution() == 0;
                s.block.select(matchers, s.from, s.to, want, sink);
            }
            sink.ones = want == Want.COUNT;
            if (to >= headFrom) head.select(matchers, Math.max(from, headFrom), to, sink);
        } finally {
            view.readLock().unlock();
        }
        TreeMap<Labels, Points> out = new TreeMap<>();
        found.forEach((l, p) -> {
            if (p.size() > 0) out.put(l, p);
        });
        return out;
    }

    /** Covers {@code [from, to]} with blocks that do not overlap, in time order, the coarsest allowed resolution first. */
    private List<Slice> plan(long from, long to, long maxResolution) {
        List<Slice> slices = new ArrayList<>();
        if (to < from) return slices;
        List<Long> preference = new ArrayList<>(), tooCoarse = new ArrayList<>();
        for (Block b : blocks) {
            long r = b.meta().resolution();
            List<Long> l = r <= maxResolution ? preference : tooCoarse;
            if (!l.contains(r)) l.add(r);
        }
        preference.sort(Comparator.reverseOrder());
        tooCoarse.sort(Comparator.naturalOrder());
        preference.addAll(tooCoarse);
        List<long[]> gaps = new ArrayList<>(List.of(new long[]{from, to}));
        for (long r : preference) {
            List<long[]> left = new ArrayList<>();
            for (long[] gap : gaps) {
                long at = gap[0];
                for (Block b : blocks) {
                    BlockMeta m = b.meta();
                    if (m.resolution() != r || m.maxTime() <= at || m.minTime() > gap[1]) continue;
                    if (m.minTime() > at) left.add(new long[]{at, m.minTime() - 1});
                    long end = Math.min(gap[1], m.maxTime() - 1);
                    slices.add(new Slice(b, Math.max(at, m.minTime()), end));
                    at = end + 1;
                }
                if (at <= gap[1]) left.add(new long[]{at, gap[1]});
            }
            gaps = left;
        }
        slices.sort(Comparator.comparingLong(Slice::from));
        return slices;
    }

    /** The windows of the coarser copies, finest first. */
    public List<Long> resolutions() {
        return options.downsample().stream().map(d -> d.resolution().toMillis()).toList();
    }

    public TreeSet<String> labelNames() {
        return fromEveryIndex(null);
    }

    public TreeSet<String> labelValues(String name) {
        return fromEveryIndex(name);
    }

    private TreeSet<String> fromEveryIndex(String name) {
        TreeSet<String> out = new TreeSet<>();
        view.readLock().lock();
        try {
            for (Block b : blocks) out.addAll(name == null ? b.labelNames() : b.labelValues(name));
        } finally {
            view.readLock().unlock();
        }
        out.addAll(name == null ? head.index().labelNames() : head.index().labelValues(name));
        return out;
    }

    // ---------------------------------------------------------------- maintenance

    /** Cuts full blocks from the head, makes the coarser copies, merges, and deletes what is too old. One caller at a time. */
    public synchronized void maintain() throws IOException {
        long span = options.block().toMillis();
        // Half a block stays behind, so that a scrape that is a little late still finds its place in memory.
        while (head.seriesCount() > 0 && head.maxTime() - alignedStart(span) >= span + span / 2) cut(span);
        downsample();
        compact();
        expire();
    }

    private long alignedStart(long span) {
        return Math.floorDiv(Math.max(head.minTime(), headFrom), span) * span;
    }

    private void cut(long span) throws IOException {
        long from = alignedStart(span), to = from + span;
        head.raiseFloor(to);
        Block block = null;
        try (BlockWriter w = new BlockWriter(blocksDir, BlockMeta.of(from, to, 0, List.of()))) {
            for (MemSeries s : head.sortedSeries()) w.add(s.labels(), s.chunks(from, to));
            Path p = w.finish();
            if (p != null) block = new Block(p);
        }
        view.writeLock().lock();
        try {
            if (block != null) blocks.add(block);
            sortBlocks();
            headFrom = to;
            head.truncate(to);
        } finally {
            view.writeLock().unlock();
        }
        cuts++;
        head.checkpoint();                                           // only now: until here the log was the second copy
    }

    private void downsample() throws IOException {
        for (StoreOptions.Downsample d : options.downsample()) {
            long r = d.resolution().toMillis();
            for (Block raw : of(0)) {
                BlockMeta m = raw.meta();
                boolean have = of(r).stream().anyMatch(b -> b.meta().minTime() < m.maxTime() && b.meta().maxTime() > m.minTime());
                if (have) continue;
                Path p = Downsampler.downsample(raw, r, blocksDir);
                if (p != null) replace(List.of(), new Block(p));
            }
        }
    }

    private void compact() throws IOException {
        TreeSet<Long> resolutions = new TreeSet<>();
        for (Block b : blocks) resolutions.add(b.meta().resolution());
        for (long r : resolutions) {
            long range = options.block().toMillis();
            for (int level = 0; level < options.levels(); level++) {
                range *= Compactor.FACTOR;
                // A block is deleted when its newest sample is too old, so a long block would keep its oldest samples long after their time.
                if (range * 3 > retention(r)) break;
                TreeMap<Long, List<Block>> groups = new TreeMap<>();
                for (Block b : of(r)) if (b.meta().duration() < range) groups.computeIfAbsent(Math.floorDiv(b.meta().minTime(), range) * range, k -> new ArrayList<>()).add(b);
                for (var g : groups.entrySet()) {
                    long end = g.getKey() + range;
                    if (g.getValue().size() < 2 || end > headFrom) continue;                    // more blocks for this window are still to come
                    Path p = Compactor.merge(g.getValue(), g.getKey(), end, blocksDir);
                    replace(g.getValue(), p == null ? null : new Block(p));
                    compactions++;
                }
            }
        }
    }

    /**
     * Age is measured against the newest sample, not against the clock on the wall: a machine that starts with a wrong clock must not
     * delete a year of history.
     */
    private void expire() throws IOException {
        long newest = Math.max(headFrom, head.maxTime());
        List<Block> old = new ArrayList<>();
        for (Block b : blocks) {
            if (b.meta().maxTime() <= newest - retention(b.meta().resolution())) old.add(b);
        }
        if (options.retentionBytes() > 0) {
            long sum = 0;
            for (Block b : of(0).reversed()) if (!old.contains(b) && (sum += b.bytes()) > options.retentionBytes()) old.add(b);
        }
        if (!old.isEmpty()) replace(old, null);
    }

    private long retention(long resolution) {
        for (StoreOptions.Downsample d : options.downsample()) if (d.resolution().toMillis() == resolution) return d.retention().toMillis();
        return options.retention().toMillis();
    }

    private List<Block> of(long resolution) {
        return blocks.stream().filter(b -> b.meta().resolution() == resolution).toList();
    }

    /** Readers see either the old blocks or the new one. Files that a running query has mapped stay readable after the delete. */
    private void replace(List<Block> gone, Block added) throws IOException {
        view.writeLock().lock();
        try {
            List<Block> next = new ArrayList<>(blocks);
            next.removeAll(gone);
            if (added != null) next.add(added);
            blocks = next;
            sortBlocks();
        } finally {
            view.writeLock().unlock();
        }
        for (Block b : gone) BlockWriter.deleteTree(b.dir);
    }

    // ---------------------------------------------------------------- numbers about the store itself

    public List<Block> blocks() {
        view.readLock().lock();
        try {
            return List.copyOf(blocks);
        } finally {
            view.readLock().unlock();
        }
    }

    public long walBytes() throws IOException {
        return wal.bytes();
    }

    public int cuts() {
        return cuts;
    }

    public int compactions() {
        return compactions;
    }

    /** Leaves the head in the log. The next start replays it, so stopping is as quick as a crash and uses the same, tested, path. */
    @Override
    public synchronized void close() throws IOException {
        wal.close();
    }
}
