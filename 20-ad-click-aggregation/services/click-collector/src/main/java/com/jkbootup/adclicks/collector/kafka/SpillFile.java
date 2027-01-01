package com.jkbootup.adclicks.collector.kafka;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Keeps clicks on the local disk while Kafka cannot take them. A browser that follows an ad link will not try again, so the collector is the
 * only one who can. One JSON text on each line.
 *
 * <p>Sending again may send a click twice (the process can stop after the sending and before the deletion). That is harmless: the click
 * id is the same, and the aggregator drops the copy.
 */
public final class SpillFile {
    private static final int BATCH = 500;
    private final Path current;
    private final Path dir;
    private FileChannel out;
    private long waiting;

    public SpillFile(Path dir) {
        this.dir = dir;
        this.current = dir.resolve("clicks.jsonl");
        try {
            Files.createDirectories(dir);
            for (Path f : files()) try (Stream<String> lines = Files.lines(f)) {
                waiting += lines.count();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public synchronized void add(byte[] json) {
        try {
            if (out == null) out = FileChannel.open(current, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            ByteBuffer line = ByteBuffer.allocate(json.length + 1).put(json).put((byte) '\n').flip();
            while (line.hasRemaining()) out.write(line);
            out.force(false);
            waiting++;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public synchronized long waiting() {
        return waiting;
    }

    /**
     * Offers all waiting clicks in batches. A file is deleted only when all its batches were taken.
     *
     * @param send returns true when the whole batch is safe in Kafka
     */
    public void drain(Predicate<List<byte[]>> send) {
        try {
            closeCurrent();
            for (Path f : files()) {
                long sent = 0;
                try (BufferedReader r = Files.newBufferedReader(f)) {
                    List<byte[]> batch = new ArrayList<>();
                    for (String line = r.readLine(); ; line = r.readLine()) {
                        if (line != null && line.endsWith("}")) batch.add(line.getBytes(StandardCharsets.UTF_8));   // the last line may be cut off by a crash
                        if (batch.size() == BATCH || (line == null && !batch.isEmpty())) {
                            if (!send.test(batch)) return;
                            sent += batch.size();
                            batch.clear();
                        }
                        if (line == null) break;
                    }
                }
                Files.delete(f);
                synchronized (this) {
                    waiting = Math.max(0, waiting - sent);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** New clicks go to a new file, so the ones that are being sent do not change. */
    private synchronized void closeCurrent() throws IOException {
        if (!Files.exists(current)) return;
        if (out != null) out.close();
        out = null;
        Files.move(current, dir.resolve("clicks-" + System.nanoTime() + ".sending"), StandardCopyOption.ATOMIC_MOVE);
    }

    private List<Path> files() throws IOException {
        try (Stream<Path> all = Files.list(dir)) {
            return all.filter(p -> p.getFileName().toString().matches("clicks(-\\d+\\.sending|\\.jsonl)")).filter(p -> !p.equals(current) || out == null).sorted().toList();
        }
    }
}
