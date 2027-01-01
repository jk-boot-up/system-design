package com.jkbootup.queue.log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/** A region of a segment file that goes to a socket. Holds the file open until it is closed. */
public final class LogSlice implements AutoCloseable {
    public static final LogSlice EMPTY = new LogSlice(null, 0, 0);

    private final Segment segment;
    private final long position;
    private final int length;
    private boolean closed;

    LogSlice(Segment segment, long position, int length) {
        this.segment = segment;
        this.position = position;
        this.length = length;
    }

    public int length() { return length; }
    public long position() { return position; }
    public FileChannel channel() { return segment.channel; }

    /** Copies the region into memory: for tests, the offset loader and the transfer mode without zero-copy. */
    public ByteBuffer toBuffer() throws IOException {
        ByteBuffer out = ByteBuffer.allocate(length);
        while (out.hasRemaining() && segment.channel.read(out, position + out.position()) > 0) { }
        return out.flip();
    }

    @Override
    public void close() {
        if (segment != null && !closed) {
            closed = true;
            segment.release();
        }
    }
}
