package com.jkbootup.metrics.storage;

import com.jkbootup.metrics.chunk.XorChunk;
import com.jkbootup.metrics.index.LabelIndex;
import com.jkbootup.metrics.index.Postings;
import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Matcher;
import com.jkbootup.metrics.model.Points;
import com.jkbootup.metrics.wal.ByteIn;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32C;

import static java.nio.file.StandardOpenOption.READ;

/**
 * An immutable block on disk. Both files are mapped into memory: the operating system keeps the parts that queries touch in its
 * page cache and drops the rest, so months of history do not need Java heap. On the heap are only the label texts and the
 * directory of posting lists.
 */
public final class Block implements LabelIndex {
    /** Where a chunk lies in the chunks file. */
    record ChunkRef(Agg agg, long minTime, long maxTime, int count, long offset, int length) {
    }

    record Series(Labels labels, List<ChunkRef> chunks) {
    }

    /** The disk returned other bytes than were written. A wrong graph is worse than none, so the query fails and says why. */
    public static final class CorruptBlockException extends RuntimeException {
        CorruptBlockException(String message) {
            super(message);
        }
    }

    final Path dir;
    private final BlockMeta meta;
    private final ByteBuffer index, chunks;
    private final long bytes;
    private final String[] symbols;
    private final int seriesTable, seriesData;
    private final Map<String, TreeMap<String, Integer>> directory = new TreeMap<>();

    Block(Path dir) throws IOException {
        this.dir = dir;
        meta = BlockMeta.parse(Files.readString(dir.resolve("meta")));
        index = map(dir.resolve("index"));
        chunks = map(dir.resolve("chunks"));
        bytes = (long) index.capacity() + chunks.capacity();
        int end = index.capacity() - 4;
        if (end < 17 || crc(index.slice(0, end)) != index.getInt(end)) throw new CorruptBlockException(dir + ": the index fails its checksum");
        if (index.get(0) != BlockWriter.VERSION) throw new CorruptBlockException(dir + ": unknown version " + index.get(0));
        ByteIn in = at(index.getInt(end - 16));
        symbols = new String[in.intVar()];
        for (int i = 0; i < symbols.length; i++) symbols[i] = in.text();
        in = at(index.getInt(end - 12));
        int n = in.intVar();
        seriesTable = in.position();
        seriesData = seriesTable + 4 * n;
        in = at(index.getInt(end - 4));
        for (int names = in.intVar(); names > 0; names--) {
            TreeMap<String, Integer> values = new TreeMap<>();
            directory.put(symbols[in.intVar()], values);
            for (int v = in.intVar(); v > 0; v--) values.put(symbols[in.intVar()], in.intVar());
        }
    }

    private static ByteBuffer map(Path file) throws IOException {
        try (FileChannel c = FileChannel.open(file, READ)) {
            return c.map(FileChannel.MapMode.READ_ONLY, 0, c.size());
        }
    }

    private static int crc(ByteBuffer b) {
        CRC32C c = new CRC32C();
        c.update(b);
        return (int) c.getValue();
    }

    private ByteIn at(int offset) {
        return new ByteIn(index.duplicate().position(offset));
    }

    public BlockMeta meta() {
        return meta;
    }

    public long bytes() {
        return bytes;
    }

    @Override
    public Collection<String> labelNames() {
        return directory.keySet();
    }

    @Override
    public Collection<String> labelValues(String name) {
        return directory.getOrDefault(name, new TreeMap<>()).keySet();
    }

    @Override
    public int[] postings(String name, String value) {
        Integer offset = directory.getOrDefault(name, new TreeMap<>()).get(value);
        if (offset == null) return Postings.NONE;
        ByteIn in = at(offset);
        int[] ids = new int[in.intVar()];
        for (int i = 0, last = 0; i < ids.length; i++) ids[i] = last += in.intVar();
        return ids;
    }

    @Override
    public int[] all() {
        int[] ids = new int[meta.series()];
        for (int i = 0; i < ids.length; i++) ids[i] = i;
        return ids;
    }

    Series series(int number) {
        ByteIn in = at(seriesData + index.getInt(seriesTable + 4 * number));
        String[] pairs = new String[2 * in.intVar()];
        for (int i = 0; i < pairs.length; i++) pairs[i] = symbols[in.intVar()];
        List<ChunkRef> refs = new ArrayList<>();
        for (int n = in.intVar(); n > 0; n--) {
            Agg agg = Agg.ALL[in.u8()];
            long min = meta.minTime() + in.zigzag(), max = min + in.varint();
            refs.add(new ChunkRef(agg, min, max, in.intVar(), in.varint(), in.intVar()));
        }
        return new Series(Labels.of(pairs), refs);
    }

    ChunkData chunk(ChunkRef r) {
        byte[] b = new byte[r.length()];
        int at = Math.toIntExact(r.offset());
        chunks.get(at + 4, b);
        if (crc(ByteBuffer.wrap(b)) != chunks.getInt(at)) throw new CorruptBlockException(dir.getFileName() + ": a chunk at " + at + " fails its checksum");
        return new ChunkData(r.agg(), r.minTime(), r.maxTime(), r.count(), b);
    }

    private void read(Series s, Agg agg, long from, long to, Points into) {
        for (ChunkRef r : s.chunks()) {
            if (r.agg() == agg && r.maxTime() >= from && r.minTime() <= to) XorChunk.read(chunk(r).bytes(), r.count(), from, to, into);
        }
    }

    void select(Collection<Matcher> matchers, long from, long to, Want want, SeriesSink sink) {
        for (int n : select(matchers)) {
            Series s = series(n);
            Points into = sink.pointsOf(s.labels());
            if (meta.resolution() == 0) read(s, Agg.RAW, from, to, into);
            else switch (want) {
                case VALUES -> read(s, Agg.LAST, from, to, into);
                case SUM -> read(s, Agg.SUM, from, to, into);
                case COUNT -> read(s, Agg.COUNT, from, to, into);
                case MIN -> read(s, Agg.MIN, from, to, into);
                case MAX -> read(s, Agg.MAX, from, to, into);
                case COUNTER -> readCounter(s, from, to, into);
            }
            sink.done(s.labels(), into);
        }
    }

    /**
     * Rebuilds a counter from three aggregates, in a form that ordinary {@code rate} understands and that joins up with raw samples
     * on either side. A window without a reset is its first and last sample. When the counter restarted inside the window, INCREASE
     * is more than LAST − FIRST; two extra points then draw one reset that adds up to the right increase:
     *
     * <pre>
     *   FIRST  →  FIRST + INCREASE − LAST  →  0  →  LAST        increases: INCREASE − LAST, then 0, then LAST
     * </pre>
     */
    private void readCounter(Series s, long from, long to, Points into) {
        Map<Agg, Points> p = new EnumMap<>(Agg.class);
        for (Agg a : new Agg[]{Agg.FIRST, Agg.LAST, Agg.INCREASE}) {
            p.put(a, new Points());
            read(s, a, Long.MIN_VALUE, Long.MAX_VALUE, p.get(a));
        }
        Points first = p.get(Agg.FIRST), last = p.get(Agg.LAST), inc = p.get(Agg.INCREASE);
        for (int i = 0; i < first.size(); i++) {
            long t0 = first.time(i), t1 = last.time(i);
            if (t1 < from) continue;
            if (t0 > to) return;
            double a = first.value(i), b = last.value(i), grown = inc.value(i);
            if (t0 >= from) into.add(t0, a);
            if (t1 - t0 > 2 && grown > b - a + Math.abs(b) * 1e-9 && t0 >= from && t1 <= to) {
                into.add(t1 - 2, a + grown - b);
                into.add(t1 - 1, 0);
            }
            if (t1 > t0 && t1 <= to) into.add(t1, b);
        }
    }
}
