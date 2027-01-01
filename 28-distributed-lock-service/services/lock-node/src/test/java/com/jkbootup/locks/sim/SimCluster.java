package com.jkbootup.locks.sim;

import com.jkbootup.locks.core.LockServer;
import com.jkbootup.locks.raft.Entry;
import com.jkbootup.locks.raft.Message;
import com.jkbootup.locks.raft.RaftConfig;
import com.jkbootup.locks.raft.RaftNode;
import com.jkbootup.locks.table.LockEvent;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.IntStream;

/**
 * A whole cluster in one thread with a clock that only moves when the next event is taken. Everything random comes from one seed, so a history that
 * breaks a rule can be replayed exactly. The rules of Raft are checked after every event, not at the end.
 */
final class SimCluster {
    static final long HEARTBEAT = 50;
    static final long ELECTION_MIN = 300;
    static final long ELECTION_MAX = 600;

    private record Event(long at, long order, Runnable action) { }

    final class Node {
        final int id;
        final SimStorage storage;
        LockServer server;                  // null while the node is down
        long life;                          // messages and timers of an earlier life are ignored
        long eventsSeen;

        Node(int id, boolean honestDisk) {
            this.id = id;
            storage = new SimStorage(honestDisk);
        }

        boolean up() {
            return server != null;
        }

        /** Runs something on this node and flushes, as the real event loop does. */
        void run(Runnable r) {
            if (!up()) return;
            r.run();
            if (up()) server.flush();
            check(this);
        }
    }

    final Random random;
    final Map<Integer, Node> nodes = new TreeMap<>();
    private final PriorityQueue<Event> queue = new PriorityQueue<>((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : Long.compare(a.order, b.order));
    private long order;
    long now;
    final Set<String> cut = new HashSet<>();        // "1>2": node 1 cannot reach node 2
    double loss;
    double repeat;
    long maxDelay = 10;
    private final long snapshotEvery;

    // What has been seen, over all nodes and all lives.
    private final Map<Long, Integer> leaderOfTerm = new HashMap<>();
    final TreeMap<Long, Entry> committed = new TreeMap<>();
    private final Map<Long, byte[]> tableAt = new HashMap<>();
    private final Map<Long, LockEvent> events = new HashMap<>();
    long delivered;

    SimCluster(long seed, int size, boolean honestDisks, long snapshotEvery) {
        this.random = new Random(seed);
        this.snapshotEvery = snapshotEvery;
        for (int i = 1; i <= size; i++) nodes.put(i, new Node(i, honestDisks));
        nodes.keySet().forEach(this::start);
    }

    void at(long time, Runnable action) {
        queue.add(new Event(Math.max(time, now), order++, action));
    }

    void after(long delay, Runnable action) {
        at(now + delay, action);
    }

    void runFor(long ms) {
        runUntil(now + ms);
    }

    void runUntil(long end) {
        while (!queue.isEmpty() && queue.peek().at <= end) {
            Event e = queue.poll();
            now = e.at;
            e.action.run();
        }
        now = end;
    }

    void start(int id) {
        Node n = nodes.get(id);
        if (n.up()) return;
        long life = ++n.life;
        n.eventsSeen = -1;
        List<Integer> members = IntStream.rangeClosed(1, nodes.size()).boxed().toList();
        RaftConfig config = new RaftConfig(id, members, HEARTBEAT, ELECTION_MIN, ELECTION_MAX, 16, snapshotEvery, snapshotEvery / 4);
        n.server = new LockServer(config, n.storage, (to, m) -> send(id, to, m), new Random(random.nextLong()), now, e -> saw(n, e), () -> n.eventsSeen = -1);
        after(random.nextInt(10), () -> tick(n, life));
    }

    private void tick(Node n, long life) {
        if (n.life != life || !n.up()) return;
        n.run(() -> n.server.tick(now));
        after(10, () -> tick(n, life));
    }

    void crash(int id) {
        Node n = nodes.get(id);
        if (!n.up()) return;
        n.server = null;
        n.life++;
        n.storage.crash();
    }

    void isolate(int id) {
        for (int other : nodes.keySet()) {
            if (other == id) continue;
            cut.add(id + ">" + other);
            cut.add(other + ">" + id);
        }
    }

    void split(Set<Integer> side) {
        for (int a : nodes.keySet()) for (int b : nodes.keySet()) if (side.contains(a) != side.contains(b)) cut.add(a + ">" + b);
    }

    void heal() {
        cut.clear();
        loss = 0;
        repeat = 0;
    }

    private void send(int from, int to, Message m) {
        int copies = random.nextDouble() < loss ? 0 : random.nextDouble() < repeat ? 2 : 1;
        for (int i = 0; i < copies; i++) {
            after(1 + random.nextLong(maxDelay), () -> {
                Node n = nodes.get(to);
                if (cut.contains(from + ">" + to) || !n.up()) return;
                delivered++;
                n.run(() -> n.server.receive(now, from, m));
            });
        }
    }

    // ---------------------------------------------------------------- the rules

    private void saw(Node n, LockEvent e) {
        if (n.eventsSeen >= 0 && e.number() != n.eventsSeen + 1) throw new AssertionError("node " + n.id + " skipped from event " + n.eventsSeen + " to " + e.number());
        n.eventsSeen = e.number();
        LockEvent other = events.putIfAbsent(e.number(), e);
        if (other != null && !other.equals(e)) throw new AssertionError("two versions of event " + e.number() + ": " + other + " and " + e);
    }

    private void check(Node n) {
        if (!n.up()) return;
        RaftNode r = n.server.raft();
        if (r.role() == RaftNode.Role.LEADER) {
            Integer other = leaderOfTerm.putIfAbsent(r.term(), n.id);
            if (other != null && other != n.id) throw new AssertionError("term " + r.term() + " has two leaders: " + other + " and " + n.id);
        }
        // Whatever one node treats as committed can never be something else on another node.
        for (long i = Math.max(n.storage.log().base(), n.storage.snapshot().lastIndex() - 1) + 1; i <= r.appliedIndex(); i++) {
            if (!n.storage.log().has(i)) continue;
            Entry mine = n.storage.log().entry(i);
            Entry first = committed.putIfAbsent(i, mine);
            if (first != null && (first.term() != mine.term() || !Arrays.equals(first.command(), mine.command()))) {
                throw new AssertionError("entry " + i + " was committed twice with different content, terms " + first.term() + " and " + mine.term());
            }
        }
        if (delivered % 50 == 0) {
            byte[] table = n.server.table().snapshot();
            byte[] other = tableAt.putIfAbsent(r.appliedIndex(), table);
            if (other != null && !Arrays.equals(other, table)) throw new AssertionError("two nodes have different tables after entry " + r.appliedIndex());
        }
    }

    Node leader() {
        Node best = null;
        for (Node n : nodes.values()) {
            if (n.up() && n.server.raft().role() == RaftNode.Role.LEADER && (best == null || n.server.raft().term() > best.server.raft().term())) best = n;
        }
        return best;
    }

    /** Runs until some leader has settled its term. */
    Node awaitLeader() {
        long limit = now + 20_000;
        while (now < limit) {
            Node l = leader();
            if (l != null && l.server.ready()) return l;
            runFor(10);
        }
        throw new AssertionError("no leader within 20 seconds");
    }
}
