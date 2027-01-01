package com.jkbootup.queue.net;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Reads what {@link Out} wrote. The bytes come from the network, so every length is checked before memory is taken for it. */
public final class In {
    private final ByteBuffer b;

    public In(ByteBuffer b) { this.b = b; }

    public byte i8() { return guard(ByteBuffer::get); }
    public short i16() { return guard(ByteBuffer::getShort); }
    public int i32() { return guard(ByteBuffer::getInt); }
    public long i64() { return guard(ByteBuffer::getLong); }
    public boolean bool() { return i8() != 0; }

    public String str() {
        int length = i16();
        if (length == -1) return null;
        byte[] bytes = new byte[checked(length)];
        b.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /** A view, not a copy: a batch goes from the network buffer to the file without another copy in between. */
    public ByteBuffer bytes() {
        int length = checked(i32());
        ByteBuffer out = b.slice(b.position(), length);
        b.position(b.position() + length);
        return out;
    }

    public <T> List<T> list(Function<In, T> each) {
        int n = checked(i32());                             // every element takes at least one byte
        var out = new ArrayList<T>(Math.min(n, 1024));
        for (int i = 0; i < n; i++) out.add(each.apply(this));
        return out;
    }

    private int checked(int length) {
        if (length < 0 || length > b.remaining()) throw new QueueException(ErrorCode.INVALID_REQUEST, "a length of " + length + " does not fit the frame");
        return length;
    }

    private <T> T guard(Function<ByteBuffer, T> read) {
        try {
            return read.apply(b);
        } catch (BufferUnderflowException e) {
            throw new QueueException(ErrorCode.INVALID_REQUEST, "the frame ends early");
        }
    }
}
