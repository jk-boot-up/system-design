package com.jkbootup.exchange.net;

import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Crc;
import com.jkbootup.exchange.core.Event;
import com.jkbootup.exchange.log.RecordFile;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;

/** One connection to the order port. The network thread reads from it, the publisher thread writes to it. */
final class Session {
    /** How many commands one connection may put in before the next connection has its turn. */
    static final int TURN = 32;
    private static final int OUT_BYTES = Event.BYTES * 4096;

    final SocketChannel channel;
    final ByteBuffer in = RecordFile.buffer(TURN * Command.BYTES);
    private ByteBuffer out;
    private boolean dirty;
    Hello hello;
    long feedPosition;

    Session(SocketChannel channel) {
        this.channel = channel;
    }

    void loggedIn(Hello h) {
        hello = h;
        if (h.role() == Hello.ORDERS) out = RecordFile.buffer(OUT_BYTES);
    }

    /** Publisher thread only. A member who does not read its reports is cut off: the exchange never waits for one of its clients. */
    boolean offer(Event e, Crc crc) {
        if (out.remaining() < Event.BYTES) {
            close();
            return false;
        }
        int at = out.position();
        e.encode(out.duplicate().order(out.order()).clear(), at, crc);
        out.position(at + Event.BYTES);
        boolean first = !dirty;
        dirty = true;
        return first;
    }

    /** @return true when nothing is left to send */
    boolean flush() {
        try {
            out.flip();
            channel.write(out);
            out.compact();
            dirty = out.position() > 0;
            return !dirty;
        } catch (IOException e) {
            close();
            return true;
        }
    }

    void close() {
        try {
            channel.close();
        } catch (IOException ignored) {
            // it is gone either way
        }
    }
}
