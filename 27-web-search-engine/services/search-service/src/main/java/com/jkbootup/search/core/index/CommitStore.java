package com.jkbootup.search.core.index;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.CRC32;

/**
 * Keeps an index on disk. Segment files are written and forced to disk under new names; then one small file, the manifest, is replaced by an atomic
 * rename. The rename is the commit: a crash at any moment leaves either the old manifest with the old files or the new one with the new files.
 */
public final class CommitStore {
    private static final String MANIFEST = "manifest";
    private static final int MAGIC = 0x4d414e49;

    /** What was committed last: the segments with their deleted pages, and the last change of the page log that they contain. */
    public record Commit(long sequence, List<Entry> entries) { }
    public record Entry(Segment segment, long[] dead) { }

    private final Path dir;
    private final Map<Segment, String> names = new IdentityHashMap<>();
    private long nextFile;
    /** For tests: runs after the segment files are safe and before the manifest is replaced. */
    Runnable beforeRename = () -> { };

    public CommitStore(Path dir) {
        this.dir = dir;
        try { Files.createDirectories(dir); } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    /** Opens the last commit. Null when there is none. Throws {@link CorruptIndexException} when a checksum is wrong. */
    public Commit open() {
        Path file = dir.resolve(MANIFEST);
        if (!Files.exists(file)) return null;
        try {
            ByteBuffer m = ByteBuffer.wrap(Files.readAllBytes(file));
            if (m.limit() < 24 || m.getInt(0) != MAGIC || crc(m, m.limit() - 4) != m.getInt(m.limit() - 4)) throw new CorruptIndexException("manifest");
            m.getInt();
            long sequence = m.getLong();
            nextFile = m.getLong();
            int n = m.getInt();
            List<Entry> entries = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String name = "segment-" + m.getLong();
                long[] dead = new long[m.getInt()];
                for (int w = 0; w < dead.length; w++) dead[w] = m.getLong();
                Path path = dir.resolve(name);
                if (!Files.exists(path)) throw new CorruptIndexException(name + " is missing");
                Segment s;
                try (FileChannel c = FileChannel.open(path)) { s = new Segment(c.map(FileChannel.MapMode.READ_ONLY, 0, c.size())); }
                s.verify();
                names.put(s, name);
                entries.add(new Entry(s, dead.length == 0 ? null : dead));
            }
            removeUnused();                                      // files of a commit that never finished
            return new Commit(sequence, entries);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (java.nio.BufferUnderflowException | IndexOutOfBoundsException | NegativeArraySizeException e) {
            throw new CorruptIndexException("unreadable: " + e);
        }
    }

    public void save(Commit commit) {
        try {
            ByteSink m = new ByteSink(1024);
            Map<Segment, String> fresh = new IdentityHashMap<>();
            for (Entry e : commit.entries())
                if (!names.containsKey(e.segment())) {
                    String name = "segment-" + nextFile++;
                    write(dir.resolve(name), e.segment().bytes());
                    fresh.put(e.segment(), name);
                }
            m.i32(MAGIC); m.i64(commit.sequence()); m.i64(nextFile); m.i32(commit.entries().size());
            for (Entry e : commit.entries()) {
                String name = fresh.getOrDefault(e.segment(), names.get(e.segment()));
                m.i64(Long.parseLong(name.substring("segment-".length())));
                m.i32(e.dead() == null ? 0 : e.dead().length);
                if (e.dead() != null) for (long w : e.dead()) m.i64(w);
            }
            m.i32(crc(ByteBuffer.wrap(m.array()), m.size()));
            Path next = dir.resolve(MANIFEST + ".new");
            write(next, m.toBuffer());
            beforeRename.run();
            Files.move(next, dir.resolve(MANIFEST), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            forceDirectory();
            names.putAll(fresh);
            Set<Segment> used = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
            commit.entries().forEach(e -> used.add(e.segment()));
            names.keySet().retainAll(used);
            removeUnused();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Forgets everything. Used when a file is damaged: the page log has all pages, so nothing is lost but time. */
    public void clear() {
        names.clear();
        try {
            Files.deleteIfExists(dir.resolve(MANIFEST));
            removeUnused();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** On Linux and macOS a deleted file stays readable for a search that still has it mapped. */
    private void removeUnused() throws IOException {
        Set<String> keep = new HashSet<>(names.values());
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : files.toList()) {
                String n = p.getFileName().toString();
                if (n.startsWith("segment-") && !keep.contains(n)) Files.deleteIfExists(p);
            }
        }
    }

    private static void write(Path file, ByteBuffer bytes) throws IOException {
        try (FileChannel c = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            while (bytes.hasRemaining()) c.write(bytes);
            c.force(true);
        }
    }

    /** The rename itself lives in the directory, so the directory must be forced too. Not every system allows it. */
    private void forceDirectory() {
        try (FileChannel c = FileChannel.open(dir, StandardOpenOption.READ)) { c.force(true); } catch (IOException ignored) { }
    }

    private static int crc(ByteBuffer b, int length) {
        CRC32 c = new CRC32();
        c.update(b.array(), 0, length);
        return (int) c.getValue();
    }
}
