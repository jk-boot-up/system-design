package com.jkbootup.exchange.net;

import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Crc;
import com.jkbootup.exchange.core.Event;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** A plain blocking client of the order port, for tests, the load generator and scripts. One thread may send while another one reads. */
public final class ExchangeClient implements AutoCloseable {
    private final Socket socket = new Socket();
    private final InputStream in;
    private final ByteBuffer out, record = ByteBuffer.allocate(Event.BYTES).order(ByteOrder.LITTLE_ENDIAN);
    private final Crc outCrc = new Crc(), inCrc = new Crc();
    private final int epoch;
    private final long eventsThen;

    /** @param batch how many commands may be collected before {@link #flush} must be called */
    public ExchangeClient(String host, int port, String secret, Hello hello, int batch, int timeoutMs) throws IOException {
        out = ByteBuffer.allocate(Command.BYTES * batch).order(ByteOrder.LITTLE_ENDIAN);
        try {
            socket.setTcpNoDelay(true);
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            socket.getOutputStream().write(hello.encode(secret, System.currentTimeMillis()));
            in = new BufferedInputStream(socket.getInputStream(), 1 << 16);
            Event e = new Event();
            read(e);
            if (e.type != Event.WELCOME) throw new RefusedException(e.reason);
            epoch = (int) e.commandSeq;
            eventsThen = e.eventSeq;
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    public static final class RefusedException extends IOException {
        public final byte reason;

        RefusedException(byte reason) {
            super("login refused: " + com.jkbootup.exchange.core.Reason.name(reason));
            this.reason = reason;
        }
    }

    public int epoch() {
        return epoch;
    }

    /** The number of the last visible event at the moment of the login. */
    public long eventsThen() {
        return eventsThen;
    }

    public void send(Command c) throws IOException {
        add(c);
        flush();
    }

    public void add(Command c) {
        int at = out.position();
        c.encode(out.duplicate().order(ByteOrder.LITTLE_ENDIAN).clear(), at, outCrc);
        out.position(at + Command.BYTES);
    }

    public void flush() throws IOException {
        socket.getOutputStream().write(out.array(), 0, out.position());
        out.clear();
    }

    public void read(Event e) throws IOException {
        if (in.readNBytes(record.array(), 0, Event.BYTES) < Event.BYTES) throw new EOFException("the exchange closed the connection");
        if (!e.decode(record, 0, inCrc)) throw new IOException("damaged event");
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
