package com.jkbootup.exchange.ha;

import com.jkbootup.exchange.Config;
import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Crc;
import com.jkbootup.exchange.log.RecordFile;
import com.jkbootup.exchange.net.Hello;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The primary's side of replication. It sends the journal from the file, starting wherever the standby stopped, so catching up after a day and following
 * live are the same loop. It also decides, together with the witness, whether results have to wait for the standby.
 */
final class Replicator implements AutoCloseable {
    private static final int BATCH = 1024;
    private static final long HEARTBEAT_MS = 100;

    private final Config config;
    private final RecordFile journal;
    private final Commit commit;
    private final Digests digests;
    private final Witness witness;
    private final int epoch;
    private final Runnable deposed;
    private final ServerSocket server;
    private final Thread thread;
    private volatile boolean running = true;
    private volatile Socket peer;
    private volatile long lastProgress = System.nanoTime();
    /** What the witness believes, as far as we know. It starts as "yes" when the last change was not confirmed to us. */
    private volatile boolean witnessSaysInSync;

    Replicator(Config config, RecordFile journal, Commit commit, Digests digests, Witness witness, int epoch, ServerSocket server, Runnable deposed) {
        this.config = config;
        this.journal = journal;
        this.commit = commit;
        this.digests = digests;
        this.witness = witness;
        this.epoch = epoch;
        this.server = server;
        this.deposed = deposed;
        witnessSaysInSync = commit.standbyRequired;
        thread = Thread.ofPlatform().name("replicator").start(this::run);
    }

    boolean standbyInSync() {
        return witnessSaysInSync && peer != null;
    }

    boolean standbyConnected() {
        return peer != null;
    }

    private void run() {
        long lostAt = System.nanoTime();
        while (running) {
            try (Socket s = server.accept()) {
                s.setTcpNoDelay(true);
                serve(s);
            } catch (SocketTimeoutException e) {
                // nobody called; look at the clock below
            } catch (IOException e) {
                if (running) Log.info(config.nodeId(), "standby lost", "why", e.getMessage(), "confirmed", commit.acked.get());
            }
            if (peer != null) {
                peer = null;
                lostAt = System.nanoTime();
            }
            if (running && commit.standbyRequired && System.nanoTime() - lostAt > config.standbyTimeoutMs() * 1_000_000) goSolo();
        }
    }

    /**
     * Results are waiting and the standby is silent. The primary may not simply go on: the standby may be alive and about to take over. The witness is asked, and
     * its row allows only one of the two.
     */
    private void goSolo() {
        try {
            if (witness.goSolo(epoch, config.nodeId())) {
                witnessSaysInSync = false;
                commit.standbyRequired = false;
                Log.info(config.nodeId(), "going on alone", "epoch", epoch);
            } else {
                stop("the standby has taken over");
            }
        } catch (Witness.UnreachableException e) {
            Log.info(config.nodeId(), "no standby and no witness: results wait", "epoch", epoch);
            pause(200);
        }
    }

    private void stop(String why) {
        running = false;
        Log.info(config.nodeId(), "deposed", "epoch", epoch, "why", why);
        deposed.run();
    }

    private void serve(Socket s) throws IOException {
        s.setSoTimeout(2_000);
        DataInputStream in = new DataInputStream(s.getInputStream());
        byte[] first = new byte[Hello.BYTES + 8];
        in.readFully(first);
        Hello h = Hello.decode(java.util.Arrays.copyOf(first, Hello.BYTES), config.secret(), System.currentTimeMillis());
        long rules = ByteBuffer.wrap(first).getLong(Hello.BYTES);
        if (h == null || h.role() != Hello.STANDBY) throw new IOException("a caller without a valid greeting");
        if (rules != config.rules().fingerprint()) throw new IOException("the standby has other rules");
        int itsEpoch = (int) (h.number2() >>> 32);
        if (itsEpoch > epoch) {
            stop("a node with epoch " + itsEpoch + " called");
            return;
        }
        long start = commonHistory(h.number1(), itsEpoch);
        commit.acked.set(0);
        lastProgress = System.nanoTime();
        peer = s;
        s.setSoTimeout(0);
        Log.info(config.nodeId(), "standby connected", "it_has", h.number1(), "continue_after", start);
        Thread acks = Thread.ofPlatform().name("standby-acks").start(() -> readAcks(s, in));
        try {
            send(s, start, h.number1());
        } finally {
            s.close();
            try {
                acks.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * The last command that both nodes have. Records are equal up to the end of the caller's newest epoch as this journal knows it; whatever the caller
     * has beyond that was written by a primary that had already lost its place, and was never confirmed to anyone.
     */
    private long commonHistory(long itsLast, int itsEpoch) {
        long low = 0, high = Math.min(itsLast, journal.written());      // epochs only grow along the journal, so halving works
        ByteBuffer b = RecordFile.buffer(Command.BYTES);
        while (low < high) {
            long mid = (low + high + 1) >>> 1;
            journal.read(mid, b, 1);
            if (b.getInt(48) <= itsEpoch) low = mid; else high = mid - 1;
        }
        return low;
    }

    private void send(Socket s, long start, long itHad) throws IOException {
        OutputStream out = s.getOutputStream();
        ByteBuffer batch = RecordFile.buffer(BATCH * Command.BYTES);
        byte[] bytes = new byte[BATCH * Command.BYTES];
        Crc crc = new Crc();
        if (start < itHad) control(out, crc, Command.TRUNCATE, start, 0);
        long next = start + 1, checked = start - start % Digests.EVERY, beat = 0;
        // Compare the past before trusting the present: a standby that already differs stops here, before it can count as "in sync".
        if (checked > 0 && digests.has(checked)) control(out, crc, Command.CHECK, checked, digests.get(checked));
        var idle = new com.jkbootup.exchange.ring.Idle(config.spin());
        while (running && !s.isClosed()) {
            int n = journal.read(next, batch, BATCH);
            if (n > 0) {
                batch.get(0, bytes, 0, n * Command.BYTES);
                out.write(bytes, 0, n * Command.BYTES);
                next += n;
            }
            long check = checked + Digests.EVERY;
            if (check < next && digests.has(check)) {
                control(out, crc, Command.CHECK, check, digests.get(check));
                checked = check;
            } else if (check + 200L * Digests.EVERY < next) {
                checked = (next - 1) / Digests.EVERY * Digests.EVERY;    // too old, its digest is no longer kept
            }
            long now = System.nanoTime();
            if (now - beat > HEARTBEAT_MS * 1_000_000) {
                control(out, crc, Command.HEARTBEAT, commit.committed(), 0);
                beat = now;
            }
            long acked = commit.acked.get(), durable = commit.durable.get();
            if (!witnessSaysInSync && acked >= durable && acked >= start) joinSync();
            if (acked >= durable) lastProgress = now;
            else if (now - lastProgress > config.standbyTimeoutMs() * 1_000_000 && commit.standbyRequired) throw new IOException("no confirmation in time");
            idle.idle(n > 0);
        }
    }

    /** First results wait for the standby, then the witness learns it. The other way round, a crash between the two could promote a standby that lacks something. */
    private void joinSync() {
        commit.standbyRequired = true;
        try {
            if (witness.inSync(epoch, config.nodeId())) {
                witnessSaysInSync = true;
                Log.info(config.nodeId(), "standby in sync", "epoch", epoch, "at", commit.acked.get());
            } else {
                stop("another node leads");
            }
        } catch (Witness.UnreachableException e) {
            // The change may have been made although the answer is missing. Until we know, both must be assumed: wait for the standby, and ask again.
            pause(100);
        }
    }

    private static void control(OutputStream out, Crc crc, byte type, long seq, long value) throws IOException {
        Command c = new Command();
        c.type = type;
        c.seq = seq;
        c.amount = value;
        ByteBuffer b = ByteBuffer.allocate(Command.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        c.encode(b, 0, crc);
        out.write(b.array());
    }

    private void readAcks(Socket s, DataInputStream in) {
        try {
            while (true) {
                long upTo = in.readLong();
                commit.acked.set(upTo);
                lastProgress = System.nanoTime();
            }
        } catch (IOException e) {
            try {
                s.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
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
        running = false;
        Socket s = peer;
        try {
            if (s != null) s.close();
            if (Thread.currentThread() != thread) thread.join();
        } catch (IOException e) {
            Log.info(config.nodeId(), "closing the replicator", "why", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
