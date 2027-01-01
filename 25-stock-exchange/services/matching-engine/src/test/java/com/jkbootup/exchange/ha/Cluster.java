package com.jkbootup.exchange.ha;

import com.jkbootup.exchange.Config;
import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Event;
import com.jkbootup.exchange.core.Rules;
import com.jkbootup.exchange.net.ExchangeClient;
import com.jkbootup.exchange.net.Hello;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/** Two real nodes with real sockets and files in one process, a line between them that can be cut, and a witness that can be hidden from either. */
final class Cluster implements AutoCloseable {
    static final String SECRET = "a-secret-only-for-the-tests-of-this-build";

    /** The witness row in memory, with the same conditions as the SQL. */
    static final class MemoryWitness {
        Witness.Seat seat;

        View view() {
            return new View();
        }

        final class View implements Witness {
            volatile boolean hidden;

            private void reach() throws UnreachableException {
                if (hidden) throw new UnreachableException(new IOException("hidden by the test"));
            }

            @Override public Seat read() throws UnreachableException {
                reach();
                synchronized (MemoryWitness.this) { return seat; }
            }

            @Override public Seat claimFirst(String node) throws UnreachableException {
                reach();
                synchronized (MemoryWitness.this) { return seat == null ? seat = new Seat(1, node, false) : seat; }
            }

            @Override public boolean goSolo(int epoch, String leader) throws UnreachableException {
                return change(epoch, leader, false);
            }

            @Override public boolean inSync(int epoch, String leader) throws UnreachableException {
                return change(epoch, leader, true);
            }

            private boolean change(int epoch, String leader, boolean inSync) throws UnreachableException {
                reach();
                synchronized (MemoryWitness.this) {
                    if (seat.epoch() != epoch || !seat.leader().equals(leader)) return false;
                    seat = new Seat(epoch, leader, inSync);
                    return true;
                }
            }

            @Override public boolean promote(int fromEpoch, String node) throws UnreachableException {
                reach();
                synchronized (MemoryWitness.this) {
                    if (seat.epoch() != fromEpoch || !seat.inSync()) return false;
                    seat = new Seat(fromEpoch + 1, node, false);
                    return true;
                }
            }
        }
    }

    /** Passes bytes on until it is cut. */
    static final class Line implements AutoCloseable {
        private final ServerSocket server = new ServerSocket(0);
        private final int to;
        private final List<Socket> open = new CopyOnWriteArrayList<>();
        private volatile boolean cut;

        Line(int to) throws IOException {
            this.to = to;
            Thread.ofVirtual().start(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket a = server.accept();
                        if (cut) { a.close(); continue; }
                        Socket b = new Socket();
                        try {
                            b.connect(new InetSocketAddress("localhost", to), 500);
                        } catch (IOException e) {
                            a.close();
                            continue;
                        }
                        a.setTcpNoDelay(true);
                        b.setTcpNoDelay(true);
                        open.add(a);
                        open.add(b);
                        pump(a, b);
                        pump(b, a);
                    } catch (IOException e) {
                        return;
                    }
                }
            });
        }

        private static void pump(Socket from, Socket to) {
            Thread.ofVirtual().start(() -> {
                try (from; to) {
                    InputStream in = from.getInputStream();
                    in.transferTo(to.getOutputStream());
                } catch (IOException ignored) {
                    // a cut line
                }
            });
        }

        int port() { return server.getLocalPort(); }

        void cut() throws IOException {
            cut = true;
            for (Socket s : open) s.close();
            open.clear();
        }

        void mend() { cut = false; }

        @Override public void close() throws IOException {
            cut();
            server.close();
        }
    }

    final class Member {
        final String name;
        final int replicationPort;
        final Path dir;
        final MemoryWitness.View view;
        volatile ExchangeNode node;
        volatile boolean stopped;
        Rules rules = Rules.STANDARD;

        Member(String name, Path dir) throws IOException {
            this.name = name;
            this.dir = dir.resolve(name);
            this.view = memory.view();
            try (ServerSocket s = new ServerSocket(0)) { replicationPort = s.getLocalPort(); }
        }

        void start() throws IOException {
            stopped = false;
            Line towardsPeer = this == a ? toB : toA;
            node = new ExchangeNode(new Config(name, dir, 0, replicationPort, "localhost", towardsPeer.port(), SECRET, rules, 400, 800, 3_000, false, Config.systemClock()),
                    view, () -> stopped = true);
        }

        /** Nothing is saved on the way out: what counts is what the journal already holds. */
        void kill() {
            node.close();
        }

        boolean leads() { return node.role() == ExchangeNode.Role.PRIMARY; }

        ExchangeClient login(byte role, int account, long from) throws IOException {
            return new ExchangeClient("localhost", node.orderPort(), SECRET, new Hello(role, account, from, 0), 4096, 5_000);
        }
    }

    final MemoryWitness memory = new MemoryWitness();
    final Member a, b;
    final Line toA, toB;

    Cluster(Path dir) throws IOException {
        a = new Member("a", dir);
        b = new Member("b", dir);
        toA = new Line(a.replicationPort);
        toB = new Line(b.replicationPort);
    }

    Cluster startBoth() throws IOException {
        a.start();
        await("a leads", () -> a.leads());
        b.start();
        await("b is in sync", () -> a.node.standbyInSync());
        return this;
    }

    static void await(String what, BooleanSupplier condition) {
        long end = System.nanoTime() + 20_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("waited 20 s for: " + what);
            try { Thread.sleep(5); } catch (InterruptedException e) { throw new IllegalStateException(e); }
        }
    }

    static void fund(ExchangeClient gateway, int... accounts) throws IOException {
        for (int account : accounts) {
            gateway.send(Command.deposit(account, -1, Rules.CASH, 1_000_000_000L));
            gateway.send(Command.deposit(account, -2, 0, 1_000_000));
        }
    }

    /** Sends one order and waits for the first word about it. */
    static Event ask(ExchangeClient c, Command order) throws IOException {
        c.send(order);
        Event e = new Event();
        do c.read(e); while (e.clientOrderId != order.clientOrderId);
        return e;
    }

    /** Sends all orders at once, because one at a time each would wait for its own forced write, and hands every answer to {@code each}. */
    static void askAll(ExchangeClient c, List<Command> orders, java.util.function.Consumer<Event> each) throws IOException {
        Thread sender = Thread.ofVirtual().start(() -> {
            try {
                for (int i = 0; i < orders.size(); i++) {
                    c.add(orders.get(i));
                    if (i % 50 == 49 || i == orders.size() - 1) c.flush();
                }
            } catch (IOException e) {
                // the reader below notices it too
            }
        });
        Event e = new Event();
        for (int left = orders.size(); left > 0; ) {
            c.read(e);
            if (e.type != Event.ACCEPTED && e.type != Event.REJECTED) continue;
            each.accept(e);
            left--;
        }
        try {
            sender.join();
        } catch (InterruptedException x) {
            throw new IllegalStateException(x);
        }
    }

    @Override
    public void close() throws IOException {
        toA.close();
        toB.close();
        for (Member m : List.of(a, b)) if (m.node != null) m.node.close();
    }
}
