package com.jkbootup.locks.net;

import com.jkbootup.locks.raft.Entry;
import com.jkbootup.locks.raft.Message;
import com.jkbootup.locks.raft.Snapshot;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** The bytes of the messages between nodes: a kind, the term, then the fields in order. */
public final class MessageCodec {
    private static final int MAX_ENTRIES = 1 << 16;
    private static final int MAX_BYTES = 256 << 20;

    private MessageCodec() { }

    public static void write(DataOutputStream out, Message message) throws IOException {
        switch (message) {
            case Message.VoteRequest m -> {
                head(out, 1, m);
                out.writeBoolean(m.probe());
                out.writeLong(m.lastIndex());
                out.writeLong(m.lastTerm());
            }
            case Message.VoteResponse m -> {
                head(out, 2, m);
                out.writeBoolean(m.probe());
                out.writeBoolean(m.granted());
            }
            case Message.AppendRequest m -> {
                head(out, 3, m);
                out.writeLong(m.prevIndex());
                out.writeLong(m.prevTerm());
                out.writeLong(m.commit());
                out.writeLong(m.round());
                out.writeInt(m.entries().size());
                for (Entry e : m.entries()) {
                    out.writeLong(e.term());            // the index follows from the position
                    bytes(out, e.command());
                }
            }
            case Message.AppendResponse m -> {
                head(out, 4, m);
                out.writeBoolean(m.success());
                out.writeLong(m.prevIndex());
                out.writeLong(m.index());
                out.writeLong(m.round());
            }
            case Message.SnapshotRequest m -> {
                head(out, 5, m);
                out.writeLong(m.snapshot().lastIndex());
                out.writeLong(m.snapshot().lastTerm());
                out.writeLong(m.round());
                bytes(out, m.snapshot().state());
            }
            case Message.TakeOver m -> head(out, 6, m);
        }
    }

    public static Message read(DataInputStream in) throws IOException {
        int kind = in.readByte();
        long term = in.readLong();
        return switch (kind) {
            case 1 -> new Message.VoteRequest(term, in.readBoolean(), in.readLong(), in.readLong());
            case 2 -> new Message.VoteResponse(term, in.readBoolean(), in.readBoolean());
            case 3 -> {
                long prevIndex = in.readLong();
                long prevTerm = in.readLong();
                long commit = in.readLong();
                long round = in.readLong();
                int n = size(in, MAX_ENTRIES);
                List<Entry> entries = new ArrayList<>(n);
                for (int i = 1; i <= n; i++) entries.add(new Entry(prevIndex + i, in.readLong(), bytes(in)));
                yield new Message.AppendRequest(term, prevIndex, prevTerm, entries, commit, round);
            }
            case 4 -> new Message.AppendResponse(term, in.readBoolean(), in.readLong(), in.readLong(), in.readLong());
            case 5 -> {
                long index = in.readLong();
                long lastTerm = in.readLong();
                long round = in.readLong();
                yield new Message.SnapshotRequest(term, new Snapshot(index, lastTerm, bytes(in)), round);
            }
            case 6 -> new Message.TakeOver(term);
            default -> throw new IOException("unknown message kind " + kind);
        };
    }

    private static void head(DataOutputStream out, int kind, Message m) throws IOException {
        out.writeByte(kind);
        out.writeLong(m.term());
    }

    private static void bytes(DataOutputStream out, byte[] b) throws IOException {
        out.writeInt(b.length);
        out.write(b);
    }

    private static byte[] bytes(DataInputStream in) throws IOException {
        byte[] b = new byte[size(in, MAX_BYTES)];
        in.readFully(b);
        return b;
    }

    private static int size(DataInputStream in, int max) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > max) throw new IOException("a length of " + n + " is not possible");
        return n;
    }
}
