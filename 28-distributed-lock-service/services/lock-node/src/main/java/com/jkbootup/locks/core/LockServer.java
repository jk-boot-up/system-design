package com.jkbootup.locks.core;

import com.jkbootup.locks.raft.Entry;
import com.jkbootup.locks.raft.Message;
import com.jkbootup.locks.raft.RaftConfig;
import com.jkbootup.locks.raft.RaftNode;
import com.jkbootup.locks.raft.RaftNode.Role;
import com.jkbootup.locks.raft.RaftStorage;
import com.jkbootup.locks.table.Command;
import com.jkbootup.locks.table.LockEvent;
import com.jkbootup.locks.table.LockTable;
import com.jkbootup.locks.table.Result;
import com.jkbootup.locks.table.Result.Status;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * One lock node: the Raft member, the lock table, and what only a leader needs, the clocks of the leases and the callers that wait. Single-threaded
 * and free of input and output, like {@link RaftNode}; the simulator and the real node run this same class.
 */
public final class LockServer implements RaftNode.Listener {
    private record Pending(long term, Consumer<Reply> callback) { }

    private record Key(String session, long request) { }

    private static final class Waiter {
        final String lock;
        final long until;
        final Consumer<Reply> callback;
        boolean stopping;

        Waiter(String lock, long until, Consumer<Reply> callback) {
            this.lock = lock;
            this.until = until;
            this.callback = callback;
        }
    }

    private static final long SCAN_EVERY_MS = 50;

    private final RaftNode raft;
    private final LockTable table;
    private final Consumer<LockEvent> watchers;
    private final Runnable watchersReset;
    private long now;
    private long scanAt;
    private long tickets;
    private long expired;

    private final Map<Long, Pending> pending = new HashMap<>();
    private final Map<Long, Consumer<Boolean>> reads = new HashMap<>();
    private final Map<Key, Waiter> waiters = new HashMap<>();

    /**
     * When each lease ends, on this leader's clock. It is never copied to the others: a new leader gives every session a full lease from the moment it
     * takes over, which can only make a lease longer than its client believes.
     */
    private final Map<String, Long> leaseEnds = new HashMap<>();
    private final Set<String> expiring = new HashSet<>();
    private boolean leading;            // leader, and everything from earlier terms has been applied

    public LockServer(RaftConfig config, RaftStorage storage, RaftNode.Network network, RandomGenerator random, long now,
                      Consumer<LockEvent> watchers, Runnable watchersReset) {
        this.now = now;
        this.watchers = watchers;
        this.watchersReset = watchersReset;
        this.table = new LockTable(this::onEvent);
        this.raft = new RaftNode(config, storage, table, network, this, random, now);
    }

    // ---------------------------------------------------------------- input

    public void tick(long time) {
        now = time;
        raft.tick(time);
        if (leading && now >= scanAt) {
            scanAt = now + SCAN_EVERY_MS;
            expireLeases();
            endLongWaits();
        }
    }

    public void receive(long time, int from, Message message) {
        now = time;
        raft.receive(time, from, message);
    }

    public void flush() {
        raft.flush();
    }

    /** Runs one command through the log. */
    public void submit(long time, Command command, Consumer<Reply> callback) {
        now = time;
        long index = raft.propose(command.encode());
        if (index < 0) callback.accept(new Reply.NotLeader(raft.leader()));
        else pending.put(index, new Pending(raft.term(), callback));
    }

    /** Takes the lock, or waits for it up to {@code waitMs}. With 0 the answer comes at once. */
    public void acquire(long time, String session, String principal, long request, String lock, long waitMs, Consumer<Reply> callback) {
        long until = time + waitMs;
        submit(time, new Command.Acquire(session, principal, request, lock, waitMs > 0), reply -> {
            if (reply instanceof Reply.Done(Result r) && r.status() == Status.QUEUED) {
                Waiter older = waiters.put(new Key(session, request), new Waiter(lock, until, callback));
                if (older != null) older.callback.accept(new Reply.Unknown());          // the same client asked again on another connection
            } else {
                callback.accept(reply);
            }
        });
    }

    /**
     * Renews a lease without writing to the log. The answer waits until a majority has confirmed this leader; a leader that was deposed without
     * noticing must not promise a lease that its successor is about to end.
     */
    public void keepAlive(long time, String session, String principal, Consumer<Reply> callback) {
        now = time;
        LockTable.Session s = table.session(session);
        if (leading && s != null && s.principal().equals(principal) && !expiring.contains(session)) leaseEnds.put(session, now + s.ttlMs());
        boolean asked = readWhenProven(ok -> {
            if (!ok) {
                callback.accept(new Reply.Unknown());
                return;
            }
            LockTable.Session x = table.session(session);
            Status status = x == null || expiring.contains(session) ? Status.NO_SESSION : x.principal().equals(principal) ? Status.OK : Status.FORBIDDEN;
            callback.accept(new Reply.Done(Result.of(status)));
        });
        if (!asked) callback.accept(new Reply.NotLeader(raft.leader()));
    }

    /** Reads the table as it is after everything that was committed before the call. */
    public void read(long time, Function<LockTable, Object> query, Consumer<Reply> callback) {
        now = time;
        boolean asked = readWhenProven(ok -> callback.accept(ok ? new Reply.Value(query.apply(table)) : new Reply.Unknown()));
        if (!asked) callback.accept(new Reply.NotLeader(raft.leader()));
    }

    private boolean readWhenProven(Consumer<Boolean> done) {
        long ticket = ++tickets;
        if (!raft.read(ticket)) return false;
        reads.put(ticket, done);
        return true;
    }

    // ---------------------------------------------------------------- leases and waits, on the leader only

    private void expireLeases() {
        List<String> over = new ArrayList<>();
        leaseEnds.forEach((session, end) -> {
            if (now >= end && !expiring.contains(session)) over.add(session);
        });
        over.sort(null);
        for (String session : over) {
            expiring.add(session);              // from here on a late renewal is refused: the decision is on its way to the log
            submit(now, new Command.ExpireSession(session), reply -> {
                if (reply instanceof Reply.Done) expired++;
            });
        }
    }

    private void endLongWaits() {
        for (Map.Entry<Key, Waiter> e : List.copyOf(waiters.entrySet())) {
            Waiter w = e.getValue();
            if (w.stopping || now < w.until) continue;
            w.stopping = true;
            // The log decides whether the wait ended before or after the grant, so both sides always agree on the outcome.
            submit(now, new Command.StopWaiting(e.getKey().session, e.getKey().request, w.lock), reply -> finish(e.getKey(), reply));
        }
    }

    private void finish(Key key, Reply reply) {
        Waiter w = waiters.remove(key);
        if (w != null) w.callback.accept(reply);
    }

    private void onEvent(LockEvent e) {
        watchers.accept(e);
        Key key = new Key(e.session(), e.request());
        if (e.type() == LockEvent.Type.GRANTED) {
            finish(key, new Reply.Done(Result.granted(e.token())));
        } else if (e.type() == LockEvent.Type.WAIT_ENDED) {
            Waiter w = waiters.get(key);
            if (w != null && !w.stopping) finish(key, new Reply.Done(Result.of(Status.NO_SESSION)));       // the session ended while it waited
        }
    }

    // ---------------------------------------------------------------- what Raft reports

    @Override
    public void applied(Entry entry, Object result) {
        if (raft.role() == Role.LEADER && entry.term() == raft.term()) {
            if (!leading) {
                leading = true;
                for (LockTable.Session s : table.sessions()) leaseEnds.put(s.id(), now + s.ttlMs());
            }
            if (!entry.isMarker()) {
                switch (Command.decode(entry.command())) {
                    case Command.OpenSession c -> {
                        LockTable.Session s = table.session(c.session());
                        if (s != null && !expiring.contains(c.session())) leaseEnds.put(c.session(), now + s.ttlMs());
                    }
                    case Command.CloseSession c -> forget(c.session());
                    case Command.ExpireSession c -> forget(c.session());
                    default -> { }
                }
            }
        }
        Pending p = pending.remove(entry.index());
        if (p != null) p.callback.accept(p.term == entry.term() ? new Reply.Done((Result) result) : new Reply.Unknown());
    }

    private void forget(String session) {
        if (table.session(session) != null) return;         // a close that was refused
        leaseEnds.remove(session);
        expiring.remove(session);
    }

    @Override
    public void readReady(long ticket) {
        reads.remove(ticket).accept(true);
    }

    @Override
    public void readFailed(long ticket) {
        reads.remove(ticket).accept(false);
    }

    @Override
    public void roleChanged(Role role, long term, int leader) {
        if (role == Role.LEADER) return;
        leading = false;
        leaseEnds.clear();
        expiring.clear();
        List<Consumer<Reply>> open = new ArrayList<>();
        pending.values().forEach(p -> open.add(p.callback));
        waiters.values().forEach(w -> open.add(w.callback));
        pending.clear();
        waiters.clear();
        open.forEach(c -> c.accept(new Reply.Unknown()));
    }

    @Override
    public void restored(long index) {
        watchersReset.run();
    }

    public RaftNode raft() {
        return raft;
    }

    public LockTable table() {
        return table;
    }

    public long expiredSessions() {
        return expired;
    }

    public boolean ready() {
        return leading;
    }
}
