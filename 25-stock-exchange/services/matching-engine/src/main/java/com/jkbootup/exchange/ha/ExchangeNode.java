package com.jkbootup.exchange.ha;

import com.jkbootup.exchange.Config;
import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Crc;
import com.jkbootup.exchange.core.Event;
import com.jkbootup.exchange.core.MatchingEngine;
import com.jkbootup.exchange.log.CorruptLogException;
import com.jkbootup.exchange.log.RecordFile;
import com.jkbootup.exchange.log.Snapshots;
import com.jkbootup.exchange.net.Hello;
import com.jkbootup.exchange.net.OrderServer;
import com.jkbootup.exchange.ring.MpscRing;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/** One node of the exchange: it rebuilds its state from disk, asks who leads, and then leads or follows. */
public final class ExchangeNode implements AutoCloseable, OrderServer.Node {
    public enum Role { STARTING, STANDBY, PRIMARY_CLOSED, PRIMARY, FAILED }

    private static final long COMMANDS_PER_SEGMENT = 1 << 20, EVENTS_PER_SEGMENT = 1 << 20;

    private final Config config;
    private final Witness witness;
    private final Runnable onStop;
    private final RecordFile journal, events;
    private final Snapshots snapshots;
    private final Digests digests = new Digests();
    private final OrderServer orders;
    private final ServerSocket replication;
    private final Thread main;

    private MatchingEngine engine;
    private volatile Role role = Role.STARTING;
    private volatile int epoch;
    private volatile boolean running = true;
    private volatile Pipeline pipeline;
    private volatile Replicator replicator;
    private volatile Commit commit;
    private volatile Socket upstream;
    private volatile long followedSeq, followedDigest, knownCommitted, recoveryMillis, replayed;
    private volatile boolean connected, diverged;
    private volatile String stoppedBecause;
    private final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();

    /** @param onStop called once when this node must not go on: it lost its place, or its disk failed. In production the process ends and is started again. */
    public ExchangeNode(Config config, Witness witness, Runnable onStop) throws IOException {
        this.config = config;
        this.witness = witness;
        this.onStop = onStop;
        journal = new RecordFile(config.dataDir().resolve("journal"), "journal", Command.BYTES, COMMANDS_PER_SEGMENT);
        events = new RecordFile(config.dataDir().resolve("events"), "events", Event.BYTES, EVENTS_PER_SEGMENT);
        snapshots = new Snapshots(config.dataDir().resolve("snapshots"));
        replication = new ServerSocket();
        replication.setReuseAddress(true);
        replication.bind(new InetSocketAddress(config.replicationPort()));
        replication.setSoTimeout(100);
        orders = new OrderServer(config.orderPort(), this, config.secret(), config.rules().maxAccounts(), config.spin(), System::currentTimeMillis);
        main = Thread.ofPlatform().name("node-" + config.nodeId()).start(this::live);
    }

    private void live() {
        try {
            recover(Long.MAX_VALUE);
            Witness.Seat seat = findSeat();
            if (seat == null) return;
            if (config.nodeId().equals(seat.leader())) lead(seat.epoch(), seat.inSync());
            else follow();
        } catch (Throwable t) {
            fail(t);
        }
    }

    // ---------------------------------------------------------------- recovery

    /**
     * Snapshot, then every command after it. The events are made again, not trusted: the file may have lost its end in a crash, and the same commands give the
     * same events with the same numbers.
     */
    private void recover(long upTo) {
        long begin = System.nanoTime();
        engine = snapshots.newest(config.rules(), Math.min(upTo, journal.written()));
        Crc crc = new Crc();
        Command c = new Command();
        long cut = journal.repairTail(engine.lastSeq(), (b, at, n) -> c.decode(b, at, crc) && c.seq == n);
        if (cut > 0) Log.info(config.nodeId(), "cut a torn end off the journal", "records", cut);
        if (events.written() < engine.nextEventSeq() - 1) {              // it was forced before the snapshot, so this is damage; rebuild everything
            engine = new MatchingEngine(config.rules());
        }
        events.truncateAfter(engine.nextEventSeq() - 1);
        long from = engine.lastSeq();
        try (EventWriter w = new EventWriter()) {
            ByteBuffer b = RecordFile.buffer(Command.BYTES * 1024);
            for (int n; (n = journal.read(engine.lastSeq() + 1, b, 1024)) > 0; ) {
                for (int i = 0; i < n; i++) {
                    if (!c.decode(b, i * Command.BYTES, crc)) throw new CorruptLogException("journal record " + (engine.lastSeq() + 1));
                    epoch = c.epoch;
                    engine.apply(c, w);
                    digests.at(c.seq, engine.digest());
                }
            }
        }
        if (journal.written() > 0) epoch = epochOfLast();
        recoveryMillis = (System.nanoTime() - begin) / 1_000_000;
        replayed = engine.lastSeq() - from;
        followedSeq = engine.lastSeq();
        followedDigest = engine.digest();
        Log.info(config.nodeId(), "recovered", "snapshot_at", from, "replayed", replayed, "last", engine.lastSeq(), "digest", Long.toHexString(engine.digest()), "ms", recoveryMillis);
    }

    private int epochOfLast() {
        ByteBuffer b = RecordFile.buffer(Command.BYTES);
        journal.read(journal.written(), b, 1);
        return b.getInt(48);
    }

    /** Collects events and appends them in large pieces. */
    private final class EventWriter implements com.jkbootup.exchange.core.EventSink, AutoCloseable {
        private final ByteBuffer batch = RecordFile.buffer(Event.BYTES * 1024);
        private final Crc crc = new Crc();
        private int n;

        @Override
        public void on(Event e) {
            e.encode(batch, n * Event.BYTES, crc);
            if (++n == 1024) flush();
        }

        void flush() {
            batch.clear().limit(n * Event.BYTES);
            events.append(batch);
            batch.clear();
            n = 0;
        }

        @Override
        public void close() {
            flush();
        }
    }

    // ---------------------------------------------------------------- who leads?

    /**
     * A small file says "this disk belongs to a node that took part before". Without it, a node whose disk was replaced would read its own name in the witness row,
     * open with an empty history, and tell the standby to throw the real one away.
     */
    private Witness.Seat findSeat() {
        Path mark = config.dataDir().resolve("member");
        while (running) {
            try {
                Witness.Seat seat = witness.read();
                boolean member = Files.exists(mark);
                if (seat == null) {
                    if (journal.written() > 0) throw new IllegalStateException("the witness is empty but this disk has a history: an operator must decide");
                    Files.writeString(mark, config.nodeId());
                    seat = witness.claimFirst(config.nodeId());
                } else if (!member) {
                    Files.writeString(mark, config.nodeId());
                    if (config.nodeId().equals(seat.leader())) {
                        Log.info(config.nodeId(), "this disk is new although I am the leader: following instead", "epoch", seat.epoch());
                        return new Witness.Seat(seat.epoch(), "", seat.inSync());
                    }
                }
                return seat;
            } catch (Witness.UnreachableException e) {
                Log.info(config.nodeId(), "waiting for the witness", "why", String.valueOf(e.getCause().getMessage()));
                pause(500);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- primary

    private void lead(int asEpoch, boolean standbyWasInSync) {
        epoch = asEpoch;
        role = Role.PRIMARY_CLOSED;
        journal.force();
        long last = engine.lastSeq();
        commit = new Commit(last, standbyWasInSync);
        Pipeline p = new Pipeline(engine, journal, events, snapshots, commit, asEpoch, config.nanosSinceEpoch(), digests, orders, config.spin(), this::fail);
        Replicator r = new Replicator(config, journal, commit, digests, witness, asEpoch, replication, () -> fail(new IllegalStateException("deposed")));
        pipeline = p;
        replicator = r;
        // The end of the recovered journal may be unknown to the standby. Until it is committed nobody may see it, so the doors stay closed.
        while (running && role == Role.PRIMARY_CLOSED && commit.committed() < last) pause(5);
        if (!running || role != Role.PRIMARY_CLOSED) return;
        role = Role.PRIMARY;
        Log.info(config.nodeId(), "open as primary", "epoch", asEpoch, "after", last);
    }

    // ---------------------------------------------------------------- standby

    private void follow() {
        role = Role.STANDBY;
        long heard = System.nanoTime();
        while (running) {
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(config.peerHost(), config.peerReplicationPort()), 300);
                heard = listen(s, heard);
            } catch (HeardAt e) {
                heard = e.at;
            } catch (IOException e) {
                pause(50);
            }
            connected = false;
            if (running && !diverged && System.nanoTime() - heard > config.suspectAfterMs() * 1_000_000) {
                Witness.Seat seat = takeOver();
                if (seat != null) {
                    lead(seat.epoch(), false);
                    return;
                }
            }
        }
    }

    /** Carries the moment of the last message out of a connection that ended with an error. */
    private static final class HeardAt extends IOException {
        final long at;

        HeardAt(long at, IOException cause) {
            super(cause);
            this.at = at;
        }
    }

    private Witness.Seat takeOver() {
        try {
            Witness.Seat seat = witness.read();
            if (seat == null) return null;
            if (config.nodeId().equals(seat.leader()) && seat.epoch() > epoch) return seat;       // an earlier attempt worked, only its answer was lost
            if (!seat.inSync()) {
                Log.info(config.nodeId(), "primary is silent, but I am not in sync and stay standby", "epoch", seat.epoch());
                pause(1_000);
                return null;
            }
            if (!witness.promote(seat.epoch(), config.nodeId())) return null;
            Log.info(config.nodeId(), "taking over", "epoch", seat.epoch() + 1, "after", engine.lastSeq());
            return new Witness.Seat(seat.epoch() + 1, config.nodeId(), false);
        } catch (Witness.UnreachableException e) {
            Log.info(config.nodeId(), "primary is silent and the witness does not answer: waiting");
            pause(200);
            return null;
        }
    }

    private long listen(Socket s, long heardBefore) throws IOException {
        long heard = heardBefore;
        upstream = s;
        s.setTcpNoDelay(true);
        s.setSoTimeout(100);
        DataOutputStream out = new DataOutputStream(s.getOutputStream());
        out.write(new Hello(Hello.STANDBY, 0, journal.written(), (long) epochOfHistory() << 32).encode(config.secret(), System.currentTimeMillis()));
        out.writeLong(config.rules().fingerprint());
        out.flush();
        InputStream in = s.getInputStream();
        byte[] bytes = new byte[Command.BYTES * 4096];
        ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN), batch = RecordFile.buffer(bytes.length);
        Crc crc = new Crc();
        Command c = new Command();
        int filled = 0;
        long snapshotRound = engine.lastSeq() / config.snapshotEvery();
        try (EventWriter w = new EventWriter()) {
            while (running) {
                int got;
                try {
                    got = in.read(bytes, filled, bytes.length - filled);
                } catch (SocketTimeoutException e) {
                    if (System.nanoTime() - heard > config.suspectAfterMs() * 1_000_000) return heard;
                    continue;
                }
                if (got < 0) return heard;
                heard = System.nanoTime();
                connected = true;
                filled += got;
                int whole = filled / Command.BYTES, run = 0;            // run = commands seen but not yet stored
                for (int i = 0; i < whole; i++) {
                    if (!c.decode(b, i * Command.BYTES, crc)) throw new IOException("damaged record from the primary");
                    if (c.type < Command.HEARTBEAT) {
                        if (c.seq != journal.written() + run + 1) throw new IOException("got command " + c.seq + " after " + (journal.written() + run));
                        run++;
                        continue;
                    }
                    run = store(b, i - run, run, batch, out, w, c, crc);
                    c.decode(b, i * Command.BYTES, crc);
                    if (!control(c, out)) return heard;
                }
                store(b, whole - run, run, batch, out, w, c, crc);
                if (engine.lastSeq() / config.snapshotEvery() != snapshotRound) {
                    snapshotRound = engine.lastSeq() / config.snapshotEvery();
                    w.flush();
                    events.force();
                    snapshots.write(engine);
                }
                System.arraycopy(bytes, whole * Command.BYTES, bytes, 0, filled - whole * Command.BYTES);
                filled -= whole * Command.BYTES;
            }
        } catch (IOException e) {
            throw new HeardAt(heard, e);
        }
        return heard;
    }

    private int epochOfHistory() {
        return journal.written() == 0 ? 0 : epochOfLast();
    }

    /** Disk first, then the confirmation, then the state: the primary waits for the confirmation, and nobody waits for the state. */
    private int store(ByteBuffer from, int first, int count, ByteBuffer batch, DataOutputStream out, EventWriter w, Command c, Crc crc) throws IOException {
        if (count == 0) return 0;
        batch.clear();
        batch.put(0, from, first * Command.BYTES, count * Command.BYTES);
        batch.limit(count * Command.BYTES);
        journal.append(batch);
        journal.force();
        out.writeLong(journal.written());
        out.flush();
        for (int i = 0; i < count; i++) {
            c.decode(from, (first + i) * Command.BYTES, crc);
            epoch = c.epoch;
            engine.apply(c, w);
            digests.at(c.seq, engine.digest());
        }
        w.flush();
        followedDigest = engine.digest();
        followedSeq = engine.lastSeq();
        return 0;
    }

    private boolean control(Command c, DataOutputStream out) throws IOException {
        switch (c.type) {
            case Command.HEARTBEAT -> {
                knownCommitted = Math.max(knownCommitted, c.seq);
                out.writeLong(journal.written());
                out.flush();
            }
            case Command.CHECK -> {
                if (digests.has(c.seq) && digests.get(c.seq) != c.amount) {
                    diverged = true;
                    // This node would answer differently from the primary, so it must never lead. It stops following: the primary goes on alone, and people look at it.
                    throw new IllegalStateException("state differs from the primary at command " + c.seq);
                }
            }
            case Command.TRUNCATE -> {
                if (c.seq < knownCommitted) throw new IllegalStateException("asked to forget confirmed commands after " + c.seq);
                Log.info(config.nodeId(), "forgetting commands that were never confirmed", "from", c.seq + 1, "to", journal.written());
                journal.truncateAfter(c.seq);
                snapshots.deleteAfter(c.seq);
                recover(c.seq);
                return false;                                           // greet again with the shorter history
            }
            default -> throw new IOException("unknown control record " + c.type);
        }
        return true;
    }

    // ---------------------------------------------------------------- end

    private void fail(Throwable t) {
        synchronized (this) {
            if (role == Role.FAILED || !running) return;
            role = Role.FAILED;
            stoppedBecause = String.valueOf(t.getMessage());
        }
        Log.info(config.nodeId(), "stopping", "why", t.toString());
        onStop.run();
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        running = false;
        try {
            Socket s = upstream;
            if (s != null) s.close();
            if (Thread.currentThread() != main) main.join();
            Pipeline p = pipeline;
            if (p != null) p.close();
            Replicator r = replicator;
            if (r != null) r.close();
            orders.close();
            replication.close();
            journal.close();
            events.close();
        } catch (IOException e) {
            Log.info(config.nodeId(), "closing", "why", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------------------------------------------------------------- questions from outside

    @Override public MpscRing door() {
        Pipeline p = pipeline;
        return role == Role.PRIMARY && p != null ? p.door : null;
    }

    @Override public int epoch() { return epoch; }
    @Override public RecordFile events() { return events; }

    @Override public long visibleEvents() {
        Pipeline p = pipeline;
        return p == null ? 0 : p.visibleEvents.get();
    }

    public CompletableFuture<Path> snapshot() {
        Pipeline p = pipeline;
        return role == Role.PRIMARY && p != null ? p.requestSnapshot() : CompletableFuture.failedFuture(new IllegalStateException("not the primary"));
    }

    public Role role() { return role; }
    public String nodeId() { return config.nodeId(); }
    public String stoppedBecause() { return stoppedBecause; }
    public int orderPort() { return orders.port(); }
    public int feedCount() { return orders.feedCount(); }
    public boolean connectedToPrimary() { return connected; }
    public boolean diverged() { return diverged; }
    public long recoveryMillis() { return recoveryMillis; }
    public long replayedCommands() { return replayed; }
    public boolean standbyInSync() { Replicator r = replicator; return r != null && r.standbyInSync(); }
    public boolean standbyConnected() { Replicator r = replicator; return r != null && r.standbyConnected(); }
    public boolean waitsForStandby() { Commit c = commit; return c != null && c.standbyRequired; }
    public long lastSeq() { Pipeline p = pipeline; return p == null ? followedSeq : p.lastSeq.get(); }
    public long committed() { Commit c = commit; return c == null ? knownCommitted : c.committed(); }
    public long durable() { Commit c = commit; return c == null ? journal.written() : c.durable.get(); }
    public long acked() { Commit c = commit; return c == null ? 0 : c.acked.get(); }
    Pipeline pipeline() { return pipeline; }

    /** Of the newest check point both nodes can name: every 1,024th command. */
    public long[] checkpoint() {
        long seq = lastSeq() / Digests.EVERY * Digests.EVERY;
        while (seq > 0 && !digests.has(seq) && seq > lastSeq() - 100L * Digests.EVERY) seq -= Digests.EVERY;
        return seq > 0 && digests.has(seq) ? new long[]{seq, digests.get(seq)} : new long[]{0, 0};
    }

    public String metrics() {
        return Metrics.text(this);
    }
}
