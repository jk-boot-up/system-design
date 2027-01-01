package com.jkbootup.exchange.gateway.wire;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;

/** One connection to whichever engine leads. Only the leader accepts a login, so trying all addresses finds it; nobody has to be told about a failover. */
public final class EngineLink implements AutoCloseable {
    private final Socket socket;
    private final InputStream in;
    private final byte[] event = new byte[Wire.EVENT];

    private EngineLink(Socket socket) throws IOException {
        this.socket = socket;
        in = new BufferedInputStream(socket.getInputStream(), 1 << 16);
    }

    public static EngineLink open(List<String> addresses, byte role, long fromEvent, String secret) throws IOException {
        IOException last = new IOException("no engine address");
        for (String address : addresses) {
            int colon = address.lastIndexOf(':');
            Socket s = new Socket();
            try {
                s.setTcpNoDelay(true);
                s.setKeepAlive(true);
                s.connect(new InetSocketAddress(address.substring(0, colon), Integer.parseInt(address.substring(colon + 1))), 1_000);
                s.setSoTimeout(2_000);
                s.getOutputStream().write(Wire.hello(role, fromEvent, secret, System.currentTimeMillis()));
                EngineLink link = new EngineLink(s);
                Wire.Event answer = link.read();
                if (answer.type() != Wire.WELCOME) throw new IOException(address + " refused: " + Wire.reason(answer.reason()));
                s.setSoTimeout(0);
                return link;
            } catch (IOException e) {
                last = e;
                s.close();
            }
        }
        throw last;
    }

    public synchronized void send(Wire.Command c) throws IOException {
        socket.getOutputStream().write(c.bytes());
    }

    public Wire.Event read() throws IOException {
        if (in.readNBytes(event, 0, event.length) < event.length) throw new EOFException("the engine closed the connection");
        return Wire.Event.of(event);
    }

    /** True when the next read would have to wait for the network. */
    public boolean drained() throws IOException {
        return in.available() < Wire.EVENT;
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
