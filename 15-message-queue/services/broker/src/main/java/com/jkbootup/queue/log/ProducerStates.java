package com.jkbootup.queue.log;

import com.jkbootup.queue.record.Batch;
import com.jkbootup.queue.record.BatchBuilder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.CRC32C;

/**
 * Remembers, for every producer that wrote to this partition, the newest batch it wrote. A retry of that batch is recognised by its sequence
 * numbers and answered with the old offset. The state is derived from the log itself, so every follower has it too and a new leader keeps
 * recognising retries.
 *
 * <p>One batch per producer is enough because a producer has at most one batch per partition on the way (see the decision record).
 */
final class ProducerStates {

    record State(int firstSequence, int lastSequence, long baseOffset, long lastOffset, long timestamp) {}

    /** What the leader should do with a batch. */
    sealed interface Verdict {
        record Accept() implements Verdict {}
        record Duplicate(long baseOffset, long lastOffset) implements Verdict {}
        record OutOfOrder(int expected, int got) implements Verdict {}
    }

    private static final Verdict ACCEPT = new Verdict.Accept();
    private final Map<Long, State> states = new HashMap<>();

    Verdict check(Batch batch) {
        if (batch.producerId() == BatchBuilder.NO_PRODUCER) return ACCEPT;
        State s = states.get(batch.producerId());
        if (s == null) return ACCEPT;                       // new here, or forgotten after its data was deleted
        if (s.firstSequence == batch.baseSequence() && s.lastSequence == batch.lastSequence()) return new Verdict.Duplicate(s.baseOffset, s.lastOffset);
        int expected = s.lastSequence + 1 & Integer.MAX_VALUE;
        return batch.baseSequence() == expected ? ACCEPT : new Verdict.OutOfOrder(expected, batch.baseSequence());
    }

    void applied(Batch b) {
        if (b.producerId() == BatchBuilder.NO_PRODUCER) return;
        states.put(b.producerId(), new State(b.baseSequence(), b.lastSequence(), b.baseOffset(), b.lastOffset(), b.maxTimestamp()));
    }

    void forgetBefore(long logStart) {
        states.values().removeIf(s -> s.lastOffset < logStart);
    }

    void clear() { states.clear(); }

    int size() { return states.size(); }

    void save(Path file) throws IOException {
        ByteBuffer out = ByteBuffer.allocate(states.size() * 40 + 4);
        states.forEach((id, s) -> out.putLong(id).putInt(s.firstSequence).putInt(s.lastSequence).putLong(s.baseOffset).putLong(s.lastOffset).putLong(s.timestamp));
        out.putInt(crc(out.array(), out.position())).flip();
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (var ch = FileChannel.open(tmp, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            while (out.hasRemaining()) ch.write(out);
            ch.force(true);
        }
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    /** False when there is no usable snapshot. */
    boolean load(Path file) throws IOException {
        if (!Files.exists(file)) return false;
        byte[] all = Files.readAllBytes(file);
        ByteBuffer in = ByteBuffer.wrap(all);
        if (all.length < 4 || (all.length - 4) % 40 != 0 || in.getInt(all.length - 4) != crc(all, all.length - 4)) return false;
        states.clear();
        while (in.remaining() > 4) states.put(in.getLong(), new State(in.getInt(), in.getInt(), in.getLong(), in.getLong(), in.getLong()));
        return true;
    }

    private static int crc(byte[] data, int length) {
        var crc = new CRC32C();
        crc.update(data, 0, length);
        return (int) crc.getValue();
    }
}
