package com.jkbootup.queue.net;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.BiConsumer;

/** Writes the body of a request or response: big-endian numbers, strings and arrays with their length in front. */
public final class Out {
    private ByteBuffer b;

    public Out() { this(128); }

    public Out(int bytes) { b = ByteBuffer.allocate(bytes); }

    private ByteBuffer room(int bytes) {
        if (b.remaining() < bytes) b = ByteBuffer.allocate(Math.max(b.capacity() * 2, b.position() + bytes)).put(b.flip());
        return b;
    }

    public Out i8(int v) { room(1).put((byte) v); return this; }
    public Out i16(int v) { room(2).putShort((short) v); return this; }
    public Out i32(int v) { room(4).putInt(v); return this; }
    public Out i64(long v) { room(8).putLong(v); return this; }
    public Out bool(boolean v) { return i8(v ? 1 : 0); }

    public Out str(String s) {
        if (s == null) return i16(-1);
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > Short.MAX_VALUE) throw new QueueException(ErrorCode.INVALID_REQUEST, "a string is too long");
        i16(bytes.length);
        room(bytes.length).put(bytes);
        return this;
    }

    public Out bytes(ByteBuffer data) {
        i32(data.remaining());
        room(data.remaining()).put(data.duplicate());
        return this;
    }

    public <T> Out list(List<T> items, BiConsumer<Out, T> each) {
        i32(items.size());
        for (T item : items) each.accept(this, item);
        return this;
    }

    public ByteBuffer done() { return b.duplicate().flip(); }
}
