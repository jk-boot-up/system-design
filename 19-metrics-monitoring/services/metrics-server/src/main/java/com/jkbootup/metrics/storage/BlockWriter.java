package com.jkbootup.metrics.storage;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.wal.ByteOut;
import com.jkbootup.metrics.wal.Wal;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.zip.CRC32C;

/**
 * Writes one immutable block: a folder with {@code chunks}, {@code index} and {@code meta}. The folder is built under a temporary
 * name, forced to the disk and renamed, so a block either exists completely or not at all.
 *
 * <pre>
 *   index := version(1) symbols series postings directory | offsets of the four parts (4 × 4 bytes) | CRC-32C (4 bytes)
 * </pre>
 *
 * Label texts are stored once, in the symbol table; everything else names them by number. Two hours of 100 000 series repeat
 * {@code __name__}, {@code job} and {@code instance} 100 000 times each, which is why this matters.
 */
final class BlockWriter implements AutoCloseable {
    static final int VERSION = 1;

    private final Path target, tmp;
    private final BlockMeta meta;
    private final OutputStream chunks;
    private long chunkOffset;
    private final Map<String, Integer> symbols = new HashMap<>();
    private final List<String> symbolList = new ArrayList<>();
    private final ByteOut series = new ByteOut();
    private final List<Integer> seriesOffsets = new ArrayList<>();
    private final TreeMap<String, TreeMap<String, List<Integer>>> postings = new TreeMap<>();
    private long samples;
    private int chunkCount;
    private Labels previous;

    BlockWriter(Path blocks, BlockMeta meta) throws IOException {
        this.meta = meta;
        this.target = blocks.resolve(meta.name());
        this.tmp = blocks.resolve(meta.name() + ".tmp");
        deleteTree(tmp);
        Files.createDirectories(tmp);
        chunks = new BufferedOutputStream(Files.newOutputStream(tmp.resolve("chunks")), 1 << 16);
    }

    /** Series must come in label order, so that merging blocks is a walk over sorted lists. */
    void add(Labels labels, Collection<ChunkData> data) throws IOException {
        if (data.isEmpty()) return;
        if (previous != null && previous.compareTo(labels) >= 0) throw new IllegalArgumentException("series out of order: " + labels);
        previous = labels;
        int number = seriesOffsets.size();
        seriesOffsets.add(series.size());
        series.varint(labels.size());
        for (int i = 0; i < labels.size(); i++) {
            series.varint(symbol(labels.name(i))).varint(symbol(labels.value(i)));
            postings.computeIfAbsent(labels.name(i), n -> new TreeMap<>()).computeIfAbsent(labels.value(i), v -> new ArrayList<>()).add(number);
        }
        series.varint(data.size());
        for (ChunkData c : data) {
            series.u8(c.agg().ordinal()).zigzag(c.minTime() - meta.minTime()).varint(c.maxTime() - c.minTime())
                    .varint(c.count()).varint(chunkOffset).varint(c.bytes().length);
            CRC32C crc = new CRC32C();
            crc.update(c.bytes());
            chunks.write(new ByteOut().i32((int) crc.getValue()).array(), 0, 4);
            chunks.write(c.bytes());
            chunkOffset += 4 + c.bytes().length;
            chunkCount++;
            if (c.agg() == Agg.RAW || c.agg() == Agg.COUNT) samples += c.count();
        }
    }

    private int symbol(String s) {
        return symbols.computeIfAbsent(s, k -> {
            symbolList.add(k);
            return symbolList.size() - 1;
        });
    }

    /** Finishes the block and returns its folder, or null when nothing was added. */
    Path finish() throws IOException {
        chunks.close();
        if (seriesOffsets.isEmpty()) {
            deleteTree(tmp);
            return null;
        }
        ByteOut out = new ByteOut().u8(VERSION);
        int atSymbols = out.size();
        out.varint(symbolList.size());
        symbolList.forEach(out::text);
        int atSeries = out.size();
        out.varint(seriesOffsets.size());
        for (int o : seriesOffsets) out.i32(o);
        out.append(series);
        int atPostings = out.size();
        ByteOut directory = new ByteOut().varint(postings.size());
        for (var name : postings.entrySet()) {
            directory.varint(symbols.get(name.getKey())).varint(name.getValue().size());
            for (var value : name.getValue().entrySet()) {
                directory.varint(symbols.get(value.getKey())).varint(out.size());
                out.varint(value.getValue().size());
                int last = 0;
                for (int id : value.getValue()) {                    // neighbours are close together, so the gaps fit in one byte
                    out.varint(id - last);
                    last = id;
                }
            }
        }
        int atDirectory = out.size();
        out.append(directory).i32(atSymbols).i32(atSeries).i32(atPostings).i32(atDirectory);
        CRC32C crc = new CRC32C();
        crc.update(out.array(), 0, out.size());
        out.i32((int) crc.getValue());
        try (OutputStream o = Files.newOutputStream(tmp.resolve("index"))) {
            o.write(out.array(), 0, out.size());
        }
        Files.writeString(tmp.resolve("meta"), meta.withCounts(seriesOffsets.size(), chunkCount, samples).toText());
        for (String f : List.of("chunks", "index", "meta")) {
            try (FileChannel c = FileChannel.open(tmp.resolve(f), StandardOpenOption.WRITE)) {
                c.force(true);
            }
        }
        Wal.forceDirectory(tmp);
        Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
        Wal.forceDirectory(target.getParent());
        return target;
    }

    @Override
    public void close() throws IOException {
        chunks.close();
        deleteTree(tmp);                                             // does nothing after finish()
    }

    static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        List<Path> all;
        try (var s = Files.walk(dir)) {
            all = s.sorted((a, b) -> b.compareTo(a)).collect(Collectors.toList());
        }
        for (Path p : all) Files.delete(p);
    }
}
