package com.jkbootup.exchange.gateway.wire;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;

/** Speaks the engine's protocol: takes commands, and sends whatever events the test puts into its history. */
final class FakeEngine implements AutoCloseable {
    final ServerSocket server = new ServerSocket(0);
    final List<Wire.Event> history;
    final BlockingQueue<ByteBuffer> commands = new LinkedBlockingQueue<>();
    private final List<Socket> open = new CopyOnWriteArrayList<>();
    volatile boolean leads;

    FakeEngine(boolean leads, List<Wire.Event> history) throws IOException {
        this.leads = leads;
        this.history = history;
        Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    open.add(s);
                    Thread.ofVirtual().start(() -> serve(s));
                } catch (IOException e) {
                    return;
                }
            }
        });
    }

    String address() {
        return "localhost:" + server.getLocalPort();
    }

    private void serve(Socket s) {
        try (s) {
            DataInputStream in = new DataInputStream(s.getInputStream());
            byte[] hello = in.readNBytes(64);
            byte role = hello[4];
            long from = ByteBuffer.wrap(hello).order(ByteOrder.LITTLE_ENDIAN).getLong(16);
            s.getOutputStream().write(Events.bytes(new Wire.Event(0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, leads ? Wire.WELCOME : (byte) 31, true, (byte) (leads ? 0 : 40), (byte) 0)));
            if (!leads) return;
            if (role == Wire.ROLE_GATEWAY) {
                while (true) {
                    byte[] c = new byte[64];
                    in.readFully(c);
                    commands.add(ByteBuffer.wrap(c).order(ByteOrder.LITTLE_ENDIAN));
                }
            }
            for (int i = (int) from - 1; !s.isClosed(); ) {
                if (i < history.size()) s.getOutputStream().write(Events.bytes(history.get(i++))); else Thread.sleep(2);
            }
        } catch (IOException | InterruptedException e) {
            // the other side left
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (Socket s : open) s.close();
    }
}
