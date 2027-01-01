package com.jkbootup.exchange.log;

import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Crc;
import com.jkbootup.exchange.core.MatchingEngine;
import com.jkbootup.exchange.core.Rules;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RecordFileTest {
    @TempDir Path dir;
    private final Crc crc = new Crc();
    private final Command c = new Command();
    private final RecordFile.Check check = (b, at, n) -> c.decode(b, at, crc) && c.seq == n;

    private RecordFile open() {
        return new RecordFile(dir, "journal", Command.BYTES, 100);
    }

    private void append(RecordFile f, long from, long to) {
        ByteBuffer b = RecordFile.buffer((int) (to - from + 1) * Command.BYTES);
        for (long n = from; n <= to; n++) {
            Command x = Command.cancel(1, 0, n * 3);
            x.seq = n;
            x.encode(b, (int) (n - from) * Command.BYTES, crc);
        }
        f.append(b.clear());
        f.force();
    }

    private List<Path> files() throws IOException {
        try (var s = Files.list(dir)) {
            return s.sorted().toList();
        }
    }

    @Test
    void recordsCrossSegmentsAndAreFoundByArithmetic() throws IOException {
        try (RecordFile f = open()) {
            append(f, 1, 250);
            assertThat(files()).extracting(p -> p.getFileName().toString()).containsExactly("journal-0000000000000001.log", "journal-0000000000000101.log", "journal-0000000000000201.log");
        }
        try (RecordFile f = open()) {
            assertThat(f.written()).isEqualTo(250);
            assertThat(f.repairTail(0, check)).isZero();
            ByteBuffer b = RecordFile.buffer(Command.BYTES * 64);
            assertThat(f.read(177, b, 64)).as("a read ends at the end of a segment").isEqualTo(24);
            c.decode(b, 0, crc);
            assertThat(c.orderId).isEqualTo(177 * 3);
            assertThat(f.read(251, b, 1)).isZero();
        }
    }

    @Test
    void aTornEndIsCutOffAndWritingGoesOn() throws IOException {
        try (RecordFile f = open()) {
            append(f, 1, 130);
        }
        try (FileChannel ch = FileChannel.open(files().get(1), StandardOpenOption.WRITE)) {
            ch.write(ByteBuffer.wrap(new byte[]{1, 2, 3}), 29 * Command.BYTES + 40);        // record 130 is half new, half old
            ch.write(ByteBuffer.wrap(new byte[17]), 30 * Command.BYTES);                    // and a piece of 131
        }
        try (RecordFile f = open()) {
            assertThat(f.repairTail(0, check)).isEqualTo(1);
            assertThat(f.written()).isEqualTo(129);
            append(f, 130, 140);
        }
        try (RecordFile f = open()) {
            assertThat(f.repairTail(0, check)).isZero();
            assertThat(f.written()).isEqualTo(140);
        }
    }

    @Test
    void damageInTheMiddleStopsTheNodeInsteadOfBeingCutOff() throws IOException {
        try (RecordFile f = open()) {
            append(f, 1, 90);
        }
        try (FileChannel ch = FileChannel.open(files().getFirst(), StandardOpenOption.WRITE)) {
            ch.write(ByteBuffer.wrap(new byte[]{9}), 40 * Command.BYTES + 20);
        }
        try (RecordFile f = open()) {
            assertThatThrownBy(() -> f.repairTail(0, check)).isInstanceOf(CorruptLogException.class).hasMessageContaining("record 41");
        }
    }

    @Test
    void aMissingSegmentIsNoticed() throws IOException {
        try (RecordFile f = open()) {
            append(f, 1, 250);
        }
        Files.delete(files().get(1));
        assertThatThrownBy(this::open).isInstanceOf(CorruptLogException.class).hasMessageContaining("missing");
    }

    @Test
    void truncatingRemovesWholeSegmentsAndPartsOfOne() throws IOException {
        try (RecordFile f = open()) {
            append(f, 1, 250);
            f.truncateAfter(100);
            assertThat(files()).hasSize(1);
            assertThat(f.written()).isEqualTo(100);
            append(f, 101, 120);
            f.truncateAfter(0);
            assertThat(files()).isEmpty();
            append(f, 1, 5);
            assertThat(f.written()).isEqualTo(5);
        }
    }

    @Test
    void aTransferStartsAtAnyByte() throws IOException {
        try (RecordFile f = open()) {
            append(f, 1, 130);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            long at = 99 * Command.BYTES + 10;
            for (long sent; (sent = f.transfer(at, 130, Channels.newChannel(out))) > 0; ) at += sent;
            assertThat(out.size()).isEqualTo(31 * Command.BYTES - 10);
        }
    }

    @Test
    void aDamagedSnapshotIsPassedOverForTheOneBefore() throws IOException {
        Snapshots s = new Snapshots(dir.resolve("snap"));
        MatchingEngine m = new MatchingEngine(Rules.STANDARD);
        for (int i = 1; i <= 2; i++) {
            Command d = Command.deposit(1, i, Rules.CASH, 100);
            d.seq = i;
            m.apply(d, e -> {});
            Path p = s.write(m);
            if (i == 2) Files.write(p, new byte[]{0}, StandardOpenOption.APPEND, StandardOpenOption.WRITE);
            if (i == 2) try (FileChannel ch = FileChannel.open(p, StandardOpenOption.WRITE)) { ch.write(ByteBuffer.wrap(new byte[]{7}), 60); }
        }
        assertThat(s.newest(Rules.STANDARD, 99).lastSeq()).isEqualTo(1);
        assertThat(s.newest(Rules.STANDARD, 0).lastSeq()).isZero();
    }
}
