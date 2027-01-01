package com.jkbootup.cache.node;

import com.jkbootup.cache.resp.RespReader;
import com.jkbootup.cache.resp.RespWriter;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Accepts connections and runs one virtual thread for each. The code reads like a blocking server from a textbook, and the runtime
 * turns the waiting into events underneath; an event loop by hand would save some memory per connection and cost all of that clarity.
 */
final class RespServer implements AutoCloseable {
    private final NodeConfig config;
    private final CommandHandler handler;
    private final Metrics metrics;
    private final ServerSocket socket = new ServerSocket();
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private final byte[] password;

    RespServer(NodeConfig config, CommandHandler handler, Metrics metrics) throws IOException {
        this.config = config;
        this.handler = handler;
        this.metrics = metrics;
        this.password = config.password().getBytes(StandardCharsets.UTF_8);
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(config.port()), 512);
        Thread.ofPlatform().daemon().name("cache-accept").start(this::acceptLoop);
    }

    private void acceptLoop() {
        while (!socket.isClosed()) {
            try {
                Socket s = socket.accept();
                if (open.size() >= config.maxConnections()) {
                    metrics.refusedConnections.increment();
                    s.close();
                    continue;
                }
                open.add(s);
                metrics.connections.increment();
                Thread.ofVirtual().name("cache-connection").start(() -> serve(s));
            } catch (IOException e) {
                if (!socket.isClosed()) Log.warn("accept-failed", "error", e.toString());
            }
        }
    }

    private void serve(Socket s) {
        try (s) {
            s.setTcpNoDelay(true);
            s.setSoTimeout(10_000);                              // the time to say the password; none after that
            RespReader in = new RespReader(s.getInputStream());
            RespWriter out = new RespWriter(s.getOutputStream());
            boolean trusted = false;
            for (byte[][] command; (command = in.readCommand()) != null; ) {
                if (trusted) handler.handle(command, out);
                else if (trusted = authenticate(command, out)) s.setSoTimeout(0);
                if (!in.hasBuffered()) out.flush();              // the whole pipeline is answered: send it in one go
            }
        } catch (IOException e) {
            // the other side went away or does not speak the protocol; either way this connection is over
        } finally {
            open.remove(s);
        }
    }

    private boolean authenticate(byte[][] command, RespWriter out) throws IOException {
        if (command.length >= 2 && new String(command[0], StandardCharsets.US_ASCII).equalsIgnoreCase("AUTH")) {
            // the last argument, so that "AUTH default <password>" of newer clients works too; compared in constant time
            if (MessageDigest.isEqual(command[command.length - 1], password)) {
                out.status("OK");
                return true;
            }
            metrics.badPasswords.increment();
            out.error("WRONGPASS wrong password");
        } else {
            out.error("NOAUTH send AUTH and the password before anything else");
        }
        return false;
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // it is closed or it never was open
        }
        for (Socket s : open)
            try {
                s.close();
            } catch (IOException ignored) {
                // same
            }
    }
}
