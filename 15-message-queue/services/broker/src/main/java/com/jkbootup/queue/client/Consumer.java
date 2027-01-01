package com.jkbootup.queue.client;

import com.jkbootup.queue.broker.Broker;
import com.jkbootup.queue.net.Api;
import com.jkbootup.queue.net.Connection;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.In;
import com.jkbootup.queue.net.Out;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.record.Batch;
import com.jkbootup.queue.record.Message;
import com.jkbootup.queue.record.TopicPartition;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads messages, alone or as a member of a group. One thread calls {@link #poll}; a second one inside sends the heartbeats.
 *
 * <p>Delivery: {@link #commit} saves the position behind everything that {@link #poll} has returned. Commit after the work is done and a crash repeats
 * messages (at least once); commit before the work and a crash skips them (at most once). For "exactly once" store the offset together with the
 * result of the work and {@link #seek} there after a restart.
 */
public final class Consumer implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(Consumer.class);

    public enum Start { EARLIEST, LATEST }

    /**
     * @param group     null reads without a group, only with {@link #assign}
     * @param start     where to begin when no position is saved, or when the saved one was already deleted
     * @param maxWaitMs how long the broker may hold a fetch open while there is nothing to read
     * @param maxPollGapMs a member that does not call poll for this long is stuck; it leaves so that others can take over
     */
    public record Options(String group, Start start, int maxWaitMs, int partitionBytes, int fetchBytes, int maxPollRecords, long maxPollGapMs) {
        public static Options group(String name) { return new Options(name, Start.EARLIEST, 500, 1 << 20, 8 << 20, 500, 300_000); }
        public Options from(Start s) { return new Options(group, s, maxWaitMs, partitionBytes, fetchBytes, maxPollRecords, maxPollGapMs); }
        public Options withMaxPollRecords(int n) { return new Options(group, start, maxWaitMs, partitionBytes, fetchBytes, n, maxPollGapMs); }
        public Options withMaxPollGap(long ms) { return new Options(group, start, maxWaitMs, partitionBytes, fetchBytes, maxPollRecords, ms); }
    }

    public record Received(TopicPartition partition, Message message) {}

    /** Called inside {@link #poll}, between two deliveries. */
    public interface Rebalance {
        /** Last chance to save results: after this call another member may read these partitions. */
        default void revoked(Collection<TopicPartition> partitions) {}
        default void assigned(Collection<TopicPartition> partitions) {}
        /** The group went on without this member. Saving results or positions is no longer allowed. */
        default void lost(Collection<TopicPartition> partitions) { }
    }

    private final ClusterClient cluster;
    private final Options options;
    private final Rebalance rebalance;
    private final Map<TopicPartition, Long> positions = new TreeMap<>();            // next offset to hand to the application
    private final Map<TopicPartition, Long> fetchFrom = new HashMap<>();            // next offset to ask for; ahead of the position
    private final Map<TopicPartition, ArrayDeque<Message>> ready = new HashMap<>();
    private final Map<Integer, Fetch> onTheWay = new HashMap<>();
    private int turn;

    // Shared with the heartbeat thread, guarded by this object's monitor.
    private final Object membership = new Object();
    private Set<String> topics = Set.of();
    private String memberId = UUID.randomUUID().toString();
    private boolean joining = true, expelled;
    private Set<TopicPartition> holding = new HashSet<>();                          // granted, and not yet given back
    private Set<TopicPartition> granted = Set.of();
    private long confirmedAt = System.nanoTime(), polledAt = System.nanoTime(), sessionNanos = TimeUnit.SECONDS.toNanos(10);
    private volatile boolean closed;
    private Thread heart;

    private record Fetch(CompletableFuture<In> answer, Map<TopicPartition, Long> asked) {}

    public Consumer(String brokers, String secret, Options options) { this(brokers, secret, options, new Rebalance() {}); }

    public Consumer(String brokers, String secret, Options options, Rebalance rebalance) {
        this.cluster = new ClusterClient(brokers, secret);
        this.options = options;
        this.rebalance = rebalance;
    }

    public String memberId() { synchronized (membership) { return memberId; } }

    // ---------- what to read ----------

    /** Joins the group and lets the coordinator choose the partitions. */
    public void subscribe(String... names) {
        if (options.group() == null) throw new IllegalStateException("subscribe needs a group");
        synchronized (membership) {
            topics = Set.of(names);
            if (heart == null) heart = Thread.ofVirtual().name("group-heartbeat").start(this::beat);
        }
    }

    /** Reads exactly these partitions, without a group protocol. */
    public void assign(Collection<TopicPartition> partitions) {
        if (heart != null) throw new IllegalStateException("already subscribed");
        start(partitions);
        positions.keySet().retainAll(partitions);
    }

    public Set<TopicPartition> assignment() { return new TreeSet<>(positions.keySet()); }

    public void seek(TopicPartition p, long offset) {
        if (!positions.containsKey(p)) throw new IllegalArgumentException(p + " is not assigned");
        positions.put(p, offset);
        fetchFrom.put(p, offset);
        ready.remove(p);
    }

    public long position(TopicPartition p) { return positions.get(p); }

    private void start(Collection<TopicPartition> partitions) {
        if (partitions.isEmpty()) return;
        Map<TopicPartition, Long> saved = options.group() == null ? Map.of() : cluster.positions(options.group(), partitions);
        for (TopicPartition p : partitions) {
            long at = saved.containsKey(p) ? saved.get(p) : cluster.offset(p, options.start() == Start.EARLIEST ? Broker.EARLIEST : Broker.LATEST);
            positions.put(p, at);
            fetchFrom.put(p, at);
        }
    }

    private void forget(Collection<TopicPartition> partitions) {
        for (TopicPartition p : List.copyOf(partitions)) {
            positions.remove(p);
            fetchFrom.remove(p);
            ready.remove(p);
        }
    }

    // ---------- poll ----------

    /** Returns messages as soon as there are any, at the latest after the timeout. Messages of one partition come in the order of their offsets. */
    public List<Received> poll(long timeoutMs) {
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (true) {
            synchronized (membership) {
                polledAt = System.nanoTime();
            }
            if (heart != null) followGroup();
            var out = drain();
            startFetches();                                 // the next data is on its way while the application works on this
            if (!out.isEmpty()) return out;
            long left = until - System.nanoTime();
            if (left <= 0 || closed) return out;
            waitForAnswer(left);
        }
    }

    private List<Received> drain() {
        collect();
        // A member that has not reached the coordinator for a session must assume that somebody else reads its partitions now.
        if (heart != null && outOfTouch()) return List.of();
        var out = new ArrayList<Received>();
        var order = new ArrayList<>(ready.keySet());
        Collections.sort(order);
        if (!order.isEmpty()) Collections.rotate(order, turn++ % order.size());     // no partition can starve the others
        for (TopicPartition p : order) {
            var queue = ready.get(p);
            while (!queue.isEmpty() && out.size() < options.maxPollRecords()) {
                Message m = queue.poll();
                out.add(new Received(p, m));
                positions.put(p, m.offset() + 1);
            }
            if (queue.isEmpty()) ready.remove(p);
        }
        return out;
    }

    private void startFetches() {
        var byLeader = new TreeMap<Integer, Map<TopicPartition, Long>>();
        for (TopicPartition p : positions.keySet()) {
            if (ready.containsKey(p) || onTheWay.values().stream().anyMatch(f -> f.asked.containsKey(p))) continue;
            try {
                byLeader.computeIfAbsent(cluster.leaderOf(p), l -> new TreeMap<>()).put(p, fetchFrom.get(p));
            } catch (IOException | QueueException e) {
                log.debug("no leader for {}: {}", p, e.toString());
            }
        }
        byLeader.forEach((leader, asked) -> {
            if (onTheWay.containsKey(leader)) return;       // one at a time per broker; the rest goes with the next one
            var out = new Out(64 * asked.size()).i32(options.maxWaitMs()).i32(1).i32(options.fetchBytes());
            out.list(List.copyOf(asked.entrySet()), (o, e) -> o.str(e.getKey().topic()).i32(e.getKey().partition()).i64(e.getValue()).i32(options.partitionBytes()));
            CompletableFuture<In> answer;
            try {
                answer = cluster.connectionTo(leader, "fetch").send(Api.FETCH, out).orTimeout(options.maxWaitMs() + 5000L, TimeUnit.MILLISECONDS);
            } catch (IOException e) {
                answer = CompletableFuture.failedFuture(e);
            }
            onTheWay.put(leader, new Fetch(answer, asked));
        });
    }

    private void waitForAnswer(long nanos) {
        long slice = Math.min(nanos, TimeUnit.MILLISECONDS.toNanos(100));           // also look for news of the group now and then
        try {
            if (onTheWay.isEmpty()) TimeUnit.NANOSECONDS.sleep(Math.min(slice, 10_000_000));
            else CompletableFuture.anyOf(onTheWay.values().stream().map(Fetch::answer).toArray(CompletableFuture[]::new)).get(slice, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            closed = true;
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            // collect() looks at each answer
        }
    }

    private void collect() {
        boolean refresh = false;
        for (int leader : List.copyOf(onTheWay.keySet())) {
            Fetch f = onTheWay.get(leader);
            if (!f.answer.isDone()) continue;
            onTheWay.remove(leader);
            if (f.answer.isCompletedExceptionally()) {
                log.debug("fetch from {} failed: {}", leader, f.answer.exceptionNow().toString());
                try {
                    cluster.connectionTo(leader, "fetch").close();                  // after a timeout the order of answers is unknown
                } catch (IOException e) {
                    // already gone
                }
                refresh = true;
                continue;
            }
            In in = f.answer.join();
            int parts = in.i32();
            var asked = f.asked.entrySet().iterator();
            for (int i = 0; i < parts; i++) {
                var e = asked.next();
                refresh |= !accept(e.getKey(), e.getValue(), in);
            }
        }
        if (refresh) {
            ClusterClient.backoff(1);
            try {
                cluster.refresh();
            } catch (IOException e) {
                log.debug("no new view: {}", e.toString());
            }
        }
    }

    /** @return false when the view is out of date */
    private boolean accept(TopicPartition p, long asked, In in) {
        var error = ErrorCode.values()[in.i16()];
        in.i64();
        in.i64();
        in.i32();
        in.i64();
        in.bool();
        ByteBuffer bytes = in.bytes();
        if (fetchFrom.getOrDefault(p, -1L) != asked) return true;                   // given away or moved with seek() in the meantime
        if (error == ErrorCode.OFFSET_OUT_OF_RANGE) {
            long at = cluster.offset(p, options.start() == Start.EARLIEST ? Broker.EARLIEST : Broker.LATEST);
            log.warn("{}: offset {} no longer exists, going on at {}", p, asked, at);
            positions.put(p, at);
            fetchFrom.put(p, at);
            return true;
        }
        if (error.retriable) return false;
        if (error != ErrorCode.NONE) throw new QueueException(error, "reading " + p);
        var queue = new ArrayDeque<Message>();
        long next = asked;
        for (Batch b : Batch.all(bytes)) {
            b.verify();                                     // the same checksum that the producer made
            for (Message m : b.messages()) if (m.offset() >= asked) queue.add(m);   // a fetch can start in the middle of a batch
            next = Math.max(next, b.nextOffset());
        }
        fetchFrom.put(p, next);
        if (!queue.isEmpty()) ready.put(p, queue);
        else if (next > asked) positions.put(p, next);      // only holes left by compaction
        return true;
    }

    // ---------- group ----------

    private boolean outOfTouch() {
        synchronized (membership) {
            return expelled || System.nanoTime() - confirmedAt > sessionNanos;
        }
    }

    /** Brings the partitions in line with what the coordinator granted. Runs inside poll, so the application is not in the middle of a message. */
    private void followGroup() {
        final Set<TopicPartition> now;
        boolean lost;
        synchronized (membership) {
            lost = expelled || System.nanoTime() - confirmedAt > sessionNanos && !holding.isEmpty();
            if (lost) {
                expelled = false;
                memberId = UUID.randomUUID().toString();
                joining = true;
                granted = Set.of();
                holding = new HashSet<>();
                confirmedAt = System.nanoTime();
            }
            now = granted;
        }
        if (lost) {
            var gone = assignment();
            log.info("lost the membership and {}", gone);
            forget(gone);
            rebalance.lost(gone);
            return;
        }
        var revoked = new TreeSet<>(positions.keySet());
        revoked.removeAll(now);
        if (!revoked.isEmpty()) {
            rebalance.revoked(revoked);
            // Everything that poll returned has been worked on, otherwise the application would not have called poll again.
            commitQuietly(revoked);
            forget(revoked);
        }
        synchronized (membership) {
            // Only now the next heartbeat gives them back. Also those that came and went between two calls of poll: nobody has read them, and without this they would
            // stay "held" for ever. One that was granted again in this very moment stays, and so does one that is about to be started below.
            holding.removeIf(p -> !granted.contains(p) && !now.contains(p) && !positions.containsKey(p));
        }
        var added = new TreeSet<>(now);
        added.removeAll(positions.keySet());
        if (!added.isEmpty()) {
            start(added);
            rebalance.assigned(added);
        }
    }

    private void commitQuietly(Collection<TopicPartition> of) {
        try {
            commit(of);
        } catch (QueueException e) {
            log.warn("positions of {} not saved, the next reader repeats some messages: {}", of, e.getMessage());
        }
    }

    private void beat() {
        while (!closed) {
            long pause = 100;
            try {
                String id;
                Out out;
                Set<TopicPartition> before;
                synchronized (membership) {
                    if (System.nanoTime() - polledAt > TimeUnit.MILLISECONDS.toNanos(options.maxPollGapMs())) {
                        if (!joining && !expelled) {
                            log.warn("poll was not called for {} ms: leaving the group so that others can go on", options.maxPollGapMs());
                            expelled = true;
                            leave(memberId);
                        }
                        out = null;
                        id = null;
                    } else {
                        id = memberId;
                        out = expelled ? null : new Out(256).str(options.group()).str(id).bool(joining).list(List.copyOf(topics), Out::str)
                                .list(List.copyOf(holding), (o, p) -> o.str(p.topic()).i32(p.partition()));
                    }
                }
                if (out != null) {
                    long sentAt = System.nanoTime();        // the coordinator counts from when it got this, which is later: the member gives up first
                    In in = cluster.connectionTo(cluster.coordinatorOf(options.group()), "group").call(Api.GROUP_HEARTBEAT, out, 3000);
                    in.i64();
                    long session = in.i64();
                    var assigned = Set.copyOf(in.list(i -> new TopicPartition(i.str(), i.i32())));
                    synchronized (membership) {
                        if (id.equals(memberId) && !expelled) {
                            joining = false;
                            confirmedAt = sentAt;
                            sessionNanos = TimeUnit.MILLISECONDS.toNanos(session);
                            holding.addAll(assigned);       // counts as held from now on, even before poll has seen it
                            granted = assigned;
                        }
                    }
                    pause = Math.clamp(session / 10, 20, 1000);
                }
            } catch (QueueException e) {
                if (e.code == ErrorCode.UNKNOWN_MEMBER) {
                    synchronized (membership) {
                        expelled = true;
                    }
                } else if (e.code.retriable) refreshQuietly();
                else log.warn("heartbeat refused: {}", e.getMessage());
            } catch (IOException e) {
                refreshQuietly();
            }
            try {
                Thread.sleep(pause);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void refreshQuietly() {
        try {
            cluster.refresh();
        } catch (IOException e) {
            log.debug("no new view: {}", e.toString());
        }
    }

    private void leave(String id) {
        try {
            Connection c = cluster.connectionTo(cluster.coordinatorOf(options.group()), "group");
            c.call(Api.LEAVE_GROUP, new Out().str(options.group()).str(id), 2000);
        } catch (IOException | QueueException e) {
            log.debug("leaving: {}", e.toString());         // the session will run out
        }
    }

    // ---------- positions ----------

    /** Saves the position behind everything poll has returned so far. Throws UNKNOWN_MEMBER or NOT_OWNER when the group went on without this member. */
    public void commit() { commit(positions.keySet()); }

    private void commit(Collection<TopicPartition> of) {
        if (options.group() == null) throw new IllegalStateException("commit needs a group");
        var save = new HashMap<TopicPartition, Long>();
        for (TopicPartition p : of) save.put(p, positions.get(p));
        if (!save.isEmpty()) cluster.commit(options.group(), heart == null ? null : memberId(), save);
    }

    /**
     * Leaves the group at once, so that the others need not wait for the session to run out. Before that the listener can save its results, while the partitions are still
     * this member's own. Does not commit by itself.
     */
    @Override
    public void close() {
        if (closed) return;
        try {
            var gone = assignment();
            if (heart != null && !gone.isEmpty()) {
                if (outOfTouch()) rebalance.lost(gone);
                else rebalance.revoked(gone);
            }
        } finally {
            closed = true;
            if (heart != null) leave(memberId());
            cluster.close();
        }
    }

    /** Disappears without a farewell, as a crashed process would. For the failure tests. */
    public void kill() {
        closed = true;
        cluster.close();
    }
}
