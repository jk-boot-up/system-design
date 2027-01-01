package com.jkbootup.locks.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.jkbootup.locks.raft.Entry;
import com.jkbootup.locks.raft.Message;
import com.jkbootup.locks.raft.Snapshot;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;

class MessageCodecTest {
    private static byte[] write(Message m) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        MessageCodec.write(new DataOutputStream(bytes), m);
        return bytes.toByteArray();
    }

    private static Message read(byte[] b) throws IOException {
        return MessageCodec.read(new DataInputStream(new ByteArrayInputStream(b)));
    }

    @Test
    void everyMessageSurvivesTheWire() throws IOException {
        for (Message m : List.of(new Message.VoteRequest(7, true, 100, 6), new Message.VoteResponse(7, false, true),
                new Message.AppendResponse(9, false, 12, 13, 14), new Message.TakeOver(3))) {
            assertEquals(m, read(write(m)));
        }
        Message.AppendRequest sent = new Message.AppendRequest(5, 41, 4, List.of(new Entry(42, 4, new byte[] {1, 2}), new Entry(43, 5, Entry.NOTHING)), 40, 77);
        Message.AppendRequest got = (Message.AppendRequest) read(write(sent));
        assertEquals(List.of(42L, 43L), got.entries().stream().map(Entry::index).toList());
        assertArrayEquals(new byte[] {1, 2}, got.entries().getFirst().command());
        assertEquals(77, got.round());
        Message.SnapshotRequest s = (Message.SnapshotRequest) read(write(new Message.SnapshotRequest(8, new Snapshot(500, 7, new byte[] {3}), 2)));
        assertEquals(500, s.snapshot().lastIndex());
        assertArrayEquals(new byte[] {3}, s.snapshot().state());
    }

    @Test
    void nonsenseIsRefusedBeforeMemoryIsReserved() throws IOException {
        assertThrows(IOException.class, () -> read(new byte[] {66, 0, 0, 0, 0, 0, 0, 0, 1}));
        byte[] b = write(new Message.AppendRequest(5, 1, 1, List.of(), 1, 1));
        b[b.length - 4] = 0x7F;                         // two thousand million entries
        assertThrows(IOException.class, () -> read(b));
    }
}
