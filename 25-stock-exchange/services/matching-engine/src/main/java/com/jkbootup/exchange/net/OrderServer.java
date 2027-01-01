package com.jkbootup.exchange.net;

import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Crc;
import com.jkbootup.exchange.core.Event;
import com.jkbootup.exchange.core.Reason;
import com.jkbootup.exchange.log.RecordFile;
import com.jkbootup.exchange.ring.Idle;
import com.jkbootup.exchange.ring.MpscRing;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.LongSupplier;

/**
 * The order port. One thread reads all connections in turns of at most {@link Session#TURN} commands, so a member that floods the door delays itself and not
 * its neighbours. When the ring behind the door is full, the thread stops reading; TCP then slows the senders down. Nothing is dropped.
 *
 * <p>Feeds have their own thread. A feed is a position in the event file: a slow reader costs a number, not memory, and cannot hold anybody up.
 */
public final class OrderServer implements AutoCloseable {
    /** What the server must know about the node behind it. */
    public interface Node {
        /** The ring to fill, or null while this node may not take orders. */
        MpscRing door();
        int epoch();
        long visibleEvents();
        RecordFile events();
    }

    private final ServerSocketChannel server;
    private final Selector selector;
    private final Node node;
    private final String secret;
    private final LongSupplier wallMillis;
    private final int maxAccounts;
    private final boolean spin;
    private final AtomicReferenceArray<Session> byAccount;
    private final ConcurrentLinkedQueue<Session> newFeeds = new ConcurrentLinkedQueue<>();
    private final Thread io, feeds;
    private volatile boolean running = true;
    private volatile int feedCount;

    // publisher thread only
    private final List<Session> dirty = new ArrayList<>();
    private final Crc outCrc = new Crc();
    private final Event report = new Event();

    public OrderServer(int port, Node node, String secret, int maxAccounts, boolean spin, LongSupplier wallMillis) throws IOException {
        this.node = node;
        this.secret = secret;
        this.maxAccounts = maxAccounts;
        this.spin = spin;
        this.wallMillis = wallMillis;
        byAccount = new AtomicReferenceArray<>(maxAccounts);
        selector = Selector.open();
        server = ServerSocketChannel.open().bind(new InetSocketAddress(port));
        server.configureBlocking(false).register(selector, SelectionKey.OP_ACCEPT);
        io = Thread.ofPlatform().name("order-io").start(this::readLoop);
        feeds = Thread.ofPlatform().name("feed").start(this::feedLoop);
    }

    public int port() {
        return server.socket().getLocalPort();
    }

    public int feedCount() {
        return feedCount;
    }

    // ---------------------------------------------------------------- reading orders

    private void readLoop() {
        Crc crc = new Crc();
        Command c = new Command();
        List<Session> waiting = new ArrayList<>();
        while (running) {
            try {
                if (waiting.isEmpty()) selector.select(100); else selector.selectNow();
                for (var it = selector.selectedKeys().iterator(); it.hasNext(); ) {
                    SelectionKey key = it.next();
                    it.remove();
                    if (!key.isValid()) continue;
                    if (key.isAcceptable()) accept();
                    else if (!waiting.contains((Session) key.attachment())) read(key, crc, c, waiting);
                }
                for (int i = waiting.size() - 1; i >= 0; i--) {
                    if (take(waiting.get(i), crc, c)) waiting.remove(i);
                }
                if (!waiting.isEmpty()) Thread.onSpinWait();
            } catch (IOException e) {
                if (running) System.err.println("order port: " + e);
            }
        }
    }

    private void accept() throws IOException {
        SocketChannel ch = server.accept();
        if (ch == null) return;
        ch.setOption(StandardSocketOptions.TCP_NODELAY, true).configureBlocking(false);
        ch.register(selector, SelectionKey.OP_READ, new Session(ch));
    }

    private void read(SelectionKey key, Crc crc, Command c, List<Session> waiting) {
        Session s = (Session) key.attachment();
        try {
            if (s.channel.read(s.in) < 0) {
                drop(s);
                return;
            }
            if (s.hello == null && !greet(key, s)) return;
            if (!take(s, crc, c)) waiting.add(s);
        } catch (IOException e) {
            drop(s);
        }
    }

    private boolean greet(SelectionKey key, Session s) throws IOException {
        if (s.in.position() < Hello.BYTES) return false;
        byte[] first = new byte[Hello.BYTES];
        s.in.flip().get(first);
        s.in.compact();
        Hello h = Hello.decode(first, secret, wallMillis.getAsLong());
        boolean known = h != null && (h.role() == Hello.GATEWAY || h.role() == Hello.FEED && h.number1() > 0
                || h.role() == Hello.ORDERS && h.account() > 0 && h.account() < maxAccounts);
        byte refused = !known ? Reason.BAD_LOGIN : node.door() == null ? Reason.NOT_PRIMARY : Reason.NONE;
        Event e = new Event();
        e.type = refused == Reason.NONE ? Event.WELCOME : Event.REFUSED;
        e.reason = refused;
        e.commandSeq = node.epoch();
        e.eventSeq = node.visibleEvents();
        ByteBuffer b = RecordFile.buffer(Event.BYTES);
        e.encode(b, 0, new Crc());
        s.channel.write(b);                                             // 80 bytes always fit into the empty buffer of a new connection
        if (refused != Reason.NONE) {
            s.close();
            return false;
        }
        s.loggedIn(h);
        if (h.role() == Hello.FEED) {
            key.cancel();
            s.feedPosition = (h.number1() - 1) * Event.BYTES;
            newFeeds.add(s);
            return false;
        }
        if (h.role() == Hello.ORDERS) {
            Session before = byAccount.getAndSet(h.account(), s);       // the newest login of a member wins: the old one is usually a dead line
            if (before != null) before.close();
        }
        return true;
    }

    /** Moves whole commands from the connection to the ring. False when the ring is full: try again before reading more. */
    private boolean take(Session s, Crc crc, Command c) {
        MpscRing door = node.door();
        if (door == null) {
            drop(s);
            return true;
        }
        ByteBuffer view = doorView(door);
        int end = s.in.position(), at = 0;
        ByteBuffer in = s.in;
        boolean all = true;
        for (; at + Command.BYTES <= end; at += Command.BYTES) {
            if (!c.decode(in, at, crc) || !allowed(s.hello, c)) {
                drop(s);
                return true;
            }
            long ticket = door.claim();
            if (ticket < 0) {
                all = false;
                break;
            }
            c.seq = System.nanoTime();                                  // the arrival time travels here until the sequencer gives the number
            int to = door.offset(ticket);
            c.encode(view, to, crc);
            door.publish(ticket);
        }
        in.position(at).limit(end);                                     // the checksum moved the position; put it back
        in.compact();
        return all;
    }

    private MpscRing viewOf;
    private ByteBuffer view;

    private ByteBuffer doorView(MpscRing door) {
        if (viewOf != door) {
            viewOf = door;
            view = door.view();
        }
        return view;
    }

    private static boolean allowed(Hello h, Command c) {
        if (h.role() == Hello.GATEWAY) return c.type >= Command.NEW && c.type <= Command.RESUME;
        return c.account == h.account() && (c.type == Command.NEW || c.type == Command.CANCEL || c.type == Command.REPLACE);
    }

    private void drop(Session s) {
        s.close();
        if (s.hello != null && s.hello.role() == Hello.ORDERS) byAccount.compareAndSet(s.hello.account(), s, null);
    }

    // ---------------------------------------------------------------- private reports: called by the publisher thread

    /** Sends an event to the member it belongs to. A trade belongs to two, and neither learns who the other was. */
    public void report(ByteBuffer events, int at) {
        report.decode(events, at, outCrc);
        if (report.type == Event.TRADE) {
            Session maker = byAccount.get(report.otherAccount);
            if (maker != null) {
                report.seenByMaker();
                report.hideCounterparty();
                send(maker);
                report.decode(events, at, outCrc);
            }
            report.hideCounterparty();
        }
        if (report.account > 0 && report.account < maxAccounts) {
            Session owner = byAccount.get(report.account);
            if (owner != null) send(owner);
        }
    }

    private void send(Session s) {
        if (s.offer(report, outCrc)) dirty.add(s);
    }

    public boolean flush() {
        boolean any = !dirty.isEmpty();
        for (int i = dirty.size() - 1; i >= 0; i--) {
            if (dirty.get(i).flush()) dirty.remove(i);
        }
        return any;
    }

    // ---------------------------------------------------------------- feeds

    private void feedLoop() {
        List<Session> open = new ArrayList<>();
        Idle idle = new Idle(spin);
        while (running) {
            boolean worked = false;
            for (Session s; (s = newFeeds.poll()) != null; ) open.add(s);
            long visible = node.visibleEvents();
            for (int i = open.size() - 1; i >= 0; i--) {
                Session s = open.get(i);
                try {
                    if (node.door() == null) throw new IOException("no longer primary");
                    long sent = node.events().transfer(s.feedPosition, visible, s.channel);
                    s.feedPosition += sent;
                    worked |= sent > 0;
                } catch (IOException e) {
                    s.close();
                    open.remove(i);
                }
            }
            feedCount = open.size();
            idle.idle(worked);
        }
        open.forEach(Session::close);
    }

    @Override
    public void close() {
        running = false;
        selector.wakeup();
        try {
            io.join();
            feeds.join();
            for (SelectionKey k : selector.keys()) k.channel().close();
            selector.close();
            server.close();
        } catch (IOException e) {
            System.err.println("closing the order port: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
