package com.jkbootup.exchange.ha;

import com.jkbootup.exchange.core.Command;
import com.jkbootup.exchange.core.Crc;
import com.jkbootup.exchange.core.Event;
import com.jkbootup.exchange.core.MatchingEngine;
import com.jkbootup.exchange.log.RecordFile;
import com.jkbootup.exchange.log.Snapshots;
import com.jkbootup.exchange.net.OrderServer;
import com.jkbootup.exchange.ops.LatencyHistogram;
import com.jkbootup.exchange.ring.Cursor;
import com.jkbootup.exchange.ring.Idle;
import com.jkbootup.exchange.ring.MpscRing;
import com.jkbootup.exchange.ring.SpscRing;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;

/**
 * The working part of the primary: three threads joined by rings.
 * <pre>
 *   door ring ─▶ engine thread ─▶ journal ring ─▶ journal thread ─▶ disk ─▶ durable
 *                     └─────────▶ event ring ───▶ publisher thread ─(waits for committed)─▶ event file, reports
 * </pre>
 * The engine does not wait for the disk. While one batch is being forced to the disk the next one collects, so a disk that needs 4 ms for each force still
 * carries hundreds of thousands of commands a second.
 */
final class Pipeline implements AutoCloseable {
    private static final int BATCH = 1024;

    private final MatchingEngine engine;
    private final RecordFile journal, events;
    private final Snapshots snapshots;
    private final Commit commit;
    private final int epoch;
    private final LongSupplier clock;
    private final Digests digests;
    private final OrderServer reports;
    private final java.util.function.Consumer<Throwable> fatal;
    private final boolean spin;

    final MpscRing door = new MpscRing(Command.BYTES, 1 << 14);
    private final SpscRing toJournal = new SpscRing(Command.BYTES, 1 << 14);
    private final SpscRing toPublish = new SpscRing(Event.BYTES, 1 << 15);
    /** Arrival times of the commands under way. There are never more of them than places in the event ring, so no entry is used twice too early. */
    private final long[] arrival = new long[1 << 16];
    final Cursor visibleEvents;
    final Cursor lastSeq;

    final LatencyHistogram matching = new LatencyHistogram(), endToEnd = new LatencyHistogram(), force = new LatencyHistogram();
    final Cursor batches = new Cursor(0);

    private volatile boolean running = true;
    private volatile CompletableFuture<Path> snapshotWanted;
    private final Thread[] threads;

    Pipeline(MatchingEngine engine, RecordFile journal, RecordFile events, Snapshots snapshots, Commit commit, int epoch, LongSupplier clock,
             Digests digests, OrderServer reports, boolean spin, java.util.function.Consumer<Throwable> fatal) {
        this.engine = engine;
        this.journal = journal;
        this.events = events;
        this.snapshots = snapshots;
        this.commit = commit;
        this.epoch = epoch;
        this.clock = clock;
        this.digests = digests;
        this.reports = reports;
        this.spin = spin;
        this.fatal = fatal;
        visibleEvents = new Cursor(engine.nextEventSeq() - 1);
        lastSeq = new Cursor(engine.lastSeq());
        threads = new Thread[]{start("engine", this::engineLoop), start("journal", this::journalLoop), start("publisher", this::publishLoop)};
    }

    /** If any of the three fails, the node stops. A half-working exchange would answer some members and not others. */
    private Thread start(String name, Runnable loop) {
        return Thread.ofPlatform().name(name).start(() -> {
            try {
                loop.run();
            } catch (Throwable t) {
                running = false;
                fatal.accept(t);
            }
        });
    }

    // ---------------------------------------------------------------- the one thread that owns the books

    private void engineLoop() {
        ByteBuffer in = door.view(), journalView = toJournal.view(), eventView = toPublish.view();
        Crc crc = new Crc();
        Command c = new Command();
        Idle idle = new Idle(spin);
        com.jkbootup.exchange.core.EventSink sink = e -> {
            int at = room(toPublish);
            if (at < 0) return;
            e.encode(eventView, at, crc);
            toPublish.publish();
        };
        long seq = engine.lastSeq(), ts = engine.lastTs();
        while (running) {
            if (snapshotWanted != null) snapshot();
            int at = door.peek();
            if (at < 0) {
                idle.idle(false);
                continue;
            }
            idle.idle(true);
            c.decode(in, at, crc);
            long arrived = c.seq;
            door.release();

            long begin = System.nanoTime();
            c.seq = ++seq;
            c.epoch = epoch;
            ts = Math.max(ts + 1, clock.getAsLong());                   // never backwards, also when the machine's clock is corrected
            c.ts = ts;
            arrival[(int) seq & arrival.length - 1] = arrived;
            int slot = room(toJournal);
            if (slot < 0) return;
            c.encode(journalView, slot, crc);
            toJournal.publish();
            engine.apply(c, sink);
            digests.at(seq, engine.digest());
            lastSeq.set(seq);
            matching.record(System.nanoTime() - begin);
        }
    }

    /** Waits for a free slot. The next stage always makes progress or the node stops, so this ends. */
    private int room(SpscRing ring) {
        int at;
        while ((at = ring.claim()) < 0) {
            if (!running) return -1;
            Thread.onSpinWait();
        }
        return at;
    }

    // ---------------------------------------------------------------- the disk

    private void journalLoop() {
        ByteBuffer from = toJournal.view(), batch = RecordFile.buffer(BATCH * Command.BYTES);
        Idle idle = new Idle(spin);
        while (running) {
            int n = Math.min(BATCH, toJournal.available());
            if (n == 0) {
                idle.idle(false);
                continue;
            }
            idle.idle(true);
            batch.clear();
            for (int i = 0; i < n; i++) batch.put(i * Command.BYTES, from, toJournal.offset(i), Command.BYTES);
            toJournal.release(n);
            batch.limit(n * Command.BYTES);
            journal.append(batch);                                      // from here the standby can read it, while this disk still works
            long begin = System.nanoTime();
            journal.force();
            force.record(System.nanoTime() - begin);
            batches.set(batches.get() + 1);
            commit.durable.set(journal.written());
        }
    }

    // ---------------------------------------------------------------- telling the world

    private void publishLoop() {
        ByteBuffer from = toPublish.view(), batch = RecordFile.buffer(BATCH * Event.BYTES);
        Idle idle = new Idle(spin);
        while (running) {
            int n = Math.min(BATCH, toPublish.available()), ready = 0;
            if (n > 0) {
                long committed = commit.committed();
                batch.clear();
                while (ready < n) {
                    int at = toPublish.offset(ready);
                    if (from.getLong(at + 8) > committed) break;        // the command number of the event
                    batch.put(ready * Event.BYTES, from, at, Event.BYTES);
                    ready++;
                }
            }
            if (ready == 0) {
                idle.idle(reports.flush());
                continue;
            }
            idle.idle(true);
            batch.limit(ready * Event.BYTES);
            events.append(batch);
            visibleEvents.set(events.written());
            batch.clear();
            for (int i = 0; i < ready; i++) {
                reports.report(batch, i * Event.BYTES);
            }
            reports.flush();
            long now = System.nanoTime();
            for (int i = 0; i < ready; i++) {
                if ((batch.get(i * Event.BYTES + 73) & Event.LAST) != 0) {
                    endToEnd.record(now - arrival[(int) batch.getLong(i * Event.BYTES + 8) & arrival.length - 1]);
                }
            }
            toPublish.release(ready);
        }
    }

    // ---------------------------------------------------------------- snapshot by hand

    CompletableFuture<Path> requestSnapshot() {
        CompletableFuture<Path> f = new CompletableFuture<>();
        snapshotWanted = f;
        return f;
    }

    /** On the primary this stops trading for as long as it takes; that is why the standby does it by itself and the primary only when asked. */
    private void snapshot() {
        CompletableFuture<Path> f = snapshotWanted;
        while (visibleEvents.get() < engine.nextEventSeq() - 1) {       // the event file must hold everything the snapshot leaves out
            if (!running) return;
            Thread.onSpinWait();
        }
        try {
            events.force();
            f.complete(snapshots.write(engine));
        } catch (RuntimeException e) {
            f.completeExceptionally(e);
        }
        snapshotWanted = null;
    }

    long journalQueue() { return toJournal.depth(); }
    long publishQueue() { return toPublish.depth(); }

    @Override
    public void close() {
        running = false;
        for (Thread t : threads) {
            if (t == Thread.currentThread()) continue;
            try {
                t.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
