package com.jkbootup.exchange.log;

import com.jkbootup.exchange.core.MatchingEngine;
import com.jkbootup.exchange.core.Rules;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.CRC32C;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

/** The state at one command, so that a start need not replay the whole day. A snapshot only saves time: the journal alone is the truth. */
public final class Snapshots {
    private static final long MAGIC = 0x4A4B_4558_534E_4150L;
    private final Path dir;

    public Snapshots(Path dir) {
        this.dir = dir;
    }

    /** Writes beside the final name and renames at the end, so a crash leaves the old snapshot or the new one, never half of one. */
    public Path write(MatchingEngine engine) {
        try {
            Files.createDirectories(dir);
            Path tmp = dir.resolve("snapshot.tmp"), done = dir.resolve("snapshot-%016d.bin".formatted(engine.lastSeq()));
            try (FileChannel ch = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                CheckedOutputStream sum = new CheckedOutputStream(new BufferedOutputStream(Channels.newOutputStream(ch), 1 << 16), new CRC32C());
                DataOutputStream o = new DataOutputStream(sum);
                o.writeLong(MAGIC);
                engine.write(o);
                o.writeLong(sum.getChecksum().getValue());
                o.flush();
                ch.force(true);
            }
            Files.move(tmp, done, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            RecordFile.syncDirectory(dir);
            List<Path> all = list();
            for (Path old : all.subList(Math.min(2, all.size()), all.size())) Files.delete(old);
            return done;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The newest snapshot that is whole and not later than {@code maxSeq}; otherwise an empty engine, which means "replay everything". */
    public MatchingEngine newest(Rules rules, long maxSeq) {
        for (Path p : list()) {
            if (seqOf(p) > maxSeq) continue;
            try (CheckedInputStream sum = new CheckedInputStream(new BufferedInputStream(Files.newInputStream(p), 1 << 16), new CRC32C())) {
                DataInputStream in = new DataInputStream(sum);
                if (in.readLong() != MAGIC) continue;
                MatchingEngine m = MatchingEngine.read(rules, in);
                long expected = sum.getChecksum().getValue();
                if (in.readLong() == expected) return m;
            } catch (IOException | RuntimeException e) {
                System.err.println("snapshot " + p.getFileName() + " cannot be used: " + e.getMessage());
            }
        }
        return new MatchingEngine(rules);
    }

    /** Snapshots of a history that was cut off must go too, or the next start would bring it back. */
    public void deleteAfter(long seq) {
        for (Path p : list()) {
            if (seqOf(p) > seq) {
                try {
                    Files.delete(p);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }

    private static long seqOf(Path p) {
        String n = p.getFileName().toString();
        return Long.parseLong(n.substring(9, n.length() - 4));
    }

    private List<Path> list() {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().matches("snapshot-\\d{16}\\.bin")).sorted(Comparator.reverseOrder()).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
