package com.jkbootup.queue.log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.TreeMap;

/**
 * Which leader wrote which part of the log: epoch → offset of its first message. Two replicas compare these lists to find the last point where
 * their logs agree. Offsets alone cannot show that, because an old and a new leader may both have written an "offset 57".
 */
final class LeaderEpochs {
    private final Path file;
    private final TreeMap<Integer, Long> starts = new TreeMap<>();

    LeaderEpochs(Path file) throws IOException {
        this.file = file;
        if (Files.exists(file)) for (String line : Files.readAllLines(file)) {
            String[] p = line.split(" ");
            starts.put(Integer.parseInt(p[0]), Long.parseLong(p[1]));
        }
    }

    /** A larger epoch begins at this offset. */
    void assign(int epoch, long offset) throws IOException {
        if (!starts.isEmpty() && epoch <= starts.lastKey()) return;
        starts.tailMap(offsetHolder(offset), true).clear();
        starts.put(epoch, offset);
        save();
    }

    // Epochs that began at or after this offset wrote nothing that is left.
    private int offsetHolder(long offset) {
        for (var e : starts.entrySet()) if (e.getValue() >= offset) return e.getKey();
        return Integer.MAX_VALUE;
    }

    int latest() { return starts.isEmpty() ? -1 : starts.lastKey(); }

    /** The largest epoch that is not above the asked one, and the offset where it ended here. */
    PartitionLog.EpochEnd endOf(int epoch, long logEnd) {
        Map.Entry<Integer, Long> known = starts.floorEntry(epoch);
        if (known == null) return new PartitionLog.EpochEnd(-1, starts.isEmpty() ? logEnd : starts.firstEntry().getValue());
        Map.Entry<Integer, Long> next = starts.higherEntry(epoch);
        return new PartitionLog.EpochEnd(known.getKey(), next == null ? logEnd : next.getValue());
    }

    /** After the end of the log was cut, epochs that lie completely behind it are forgotten. */
    void truncateTo(long logEnd) throws IOException {
        if (starts.values().removeIf(start -> start >= logEnd)) save();
    }

    void clear() throws IOException {
        starts.clear();
        save();
    }

    private void save() throws IOException {
        var text = new StringBuilder();
        starts.forEach((e, o) -> text.append(e).append(' ').append(o).append('\n'));
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, text);
        try (var ch = java.nio.channels.FileChannel.open(tmp, java.nio.file.StandardOpenOption.WRITE)) {
            ch.force(true);
        }
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    @Override
    public String toString() { return starts.toString(); }
}
