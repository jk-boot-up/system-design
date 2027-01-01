package com.jkbootup.locks.table;

import com.jkbootup.locks.raft.StateMachine;
import com.jkbootup.locks.table.LockEvent.Type;
import com.jkbootup.locks.table.Result.Status;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Sessions, locks and queues of waiters: the state that Raft copies to every node.
 *
 * <p>Sorted maps are used on purpose. When a session ends, its locks go to the next waiters in name order; with a hash map that order, and so the
 * tokens, could differ between nodes.
 *
 * <p>A lock that nobody holds takes no memory. That is possible because tokens come from one counter for the whole table: with a counter per lock,
 * forgetting a lock would restart its tokens at 1 and an old holder would look newer than the present one.
 */
public final class LockTable implements StateMachine {
    // Limits are constants, not settings: if two nodes were configured differently they would accept different commands and drift apart.
    public static final int MAX_SESSIONS = 100_000;
    public static final int MAX_LOCKS_PER_SESSION = 1_000;
    public static final int MAX_WAITERS_PER_LOCK = 10_000;

    public static final class Session {
        final String id;
        final String principal;
        final String owner;
        final int ttlMs;
        long lastRequest;
        final TreeSet<String> locks = new TreeSet<>();          // held or waited for

        Session(String id, String principal, String owner, int ttlMs) {
            this.id = id;
            this.principal = principal;
            this.owner = owner;
            this.ttlMs = ttlMs;
        }

        public String id() {
            return id;
        }

        public String principal() {
            return principal;
        }

        public String owner() {
            return owner;
        }

        public int ttlMs() {
            return ttlMs;
        }

        public Collection<String> locks() {
            return Collections.unmodifiableSet(locks);
        }
    }

    private record Claim(String session, long request) { }

    private static final class Lock {
        Claim holder;
        long token;
        final ArrayDeque<Claim> waiters = new ArrayDeque<>();
    }

    public record LockView(String name, String session, String owner, long token, int waiters) { }

    private final TreeMap<String, Session> sessions = new TreeMap<>();
    private final TreeMap<String, Lock> locks = new TreeMap<>();
    private long lastToken;
    private long lastEvent;
    private int waiting;
    private final Consumer<LockEvent> events;

    public LockTable(Consumer<LockEvent> events) {
        this.events = events;
    }

    @Override
    public Object apply(long index, byte[] command) {
        return apply(Command.decode(command));
    }

    public Result apply(Command command) {
        return switch (command) {
            case Command.OpenSession c -> open(c);
            case Command.CloseSession c -> {
                Session s = sessions.get(c.session());
                if (s == null) yield Result.of(Status.OK);                  // closing twice is fine
                if (!s.principal.equals(c.principal())) yield Result.of(Status.FORBIDDEN);
                yield end(s, Type.RELEASED);
            }
            case Command.ExpireSession c -> {
                Session s = sessions.get(c.session());
                yield s == null ? Result.of(Status.OK) : end(s, Type.LEASE_EXPIRED);
            }
            case Command.Acquire c -> acquire(c);
            case Command.Release c -> release(c);
            case Command.StopWaiting c -> stopWaiting(c);
        };
    }

    private Result open(Command.OpenSession c) {
        Session s = sessions.get(c.session());
        if (s != null) return Result.of(s.principal.equals(c.principal()) ? Status.ALREADY_OPEN : Status.FORBIDDEN);
        if (sessions.size() >= MAX_SESSIONS) return Result.of(Status.LIMIT);
        sessions.put(c.session(), new Session(c.session(), c.principal(), c.owner(), c.ttlMs()));
        return Result.of(Status.OK);
    }

    private Result acquire(Command.Acquire c) {
        Session s = sessions.get(c.session());
        if (s == null) return Result.of(Status.NO_SESSION);
        if (!s.principal.equals(c.principal())) return Result.of(Status.FORBIDDEN);
        Claim claim = new Claim(c.session(), c.request());
        Lock lock = locks.get(c.lock());
        if (lock != null) {
            if (lock.holder.equals(claim)) return Result.granted(lock.token);           // the answer was lost; here it is again
            if (lock.waiters.contains(claim)) return queued(lock, claim);
            if (s.locks.contains(c.lock())) return Result.of(Status.ALREADY_HELD);      // two threads of one session must not both think they own it
        }
        // Without this rule a delayed copy of an acquire could arrive after the release and take the lock for somebody who has gone home.
        if (c.request() <= s.lastRequest) return Result.of(Status.OLD_REQUEST);
        s.lastRequest = c.request();
        if (lock != null && !c.queue()) return new Result(Status.BUSY, 0, sessions.get(lock.holder.session).owner, lock.waiters.size());
        if (s.locks.size() >= MAX_LOCKS_PER_SESSION) return Result.of(Status.LIMIT);
        if (lock == null) {
            lock = new Lock();
            locks.put(c.lock(), lock);
            s.locks.add(c.lock());
            return grant(c.lock(), lock, claim);
        }
        if (lock.waiters.size() >= MAX_WAITERS_PER_LOCK) return Result.of(Status.LIMIT);
        lock.waiters.add(claim);
        waiting++;
        s.locks.add(c.lock());
        emit(Type.QUEUED, c.lock(), claim, 0);
        return queued(lock, claim);
    }

    private Result queued(Lock lock, Claim claim) {
        int ahead = 0;
        for (Claim w : lock.waiters) {
            if (w.equals(claim)) break;
            ahead++;
        }
        return new Result(Status.QUEUED, 0, sessions.get(lock.holder.session).owner, ahead);
    }

    private Result grant(String name, Lock lock, Claim claim) {
        lock.holder = claim;
        lock.token = ++lastToken;
        emit(Type.GRANTED, name, claim, lock.token);
        return Result.granted(lock.token);
    }

    private Result release(Command.Release c) {
        Session s = sessions.get(c.session());
        if (s != null && !s.principal.equals(c.principal())) return Result.of(Status.FORBIDDEN);
        Lock lock = locks.get(c.lock());
        // The token, not only the session, must fit: a repeated release must not free a lock that the same session took again since.
        if (lock == null || !lock.holder.session.equals(c.session()) || lock.token != c.token()) return Result.of(Status.NOT_HOLDER);
        s.locks.remove(c.lock());
        free(c.lock(), lock, Type.RELEASED);
        return Result.of(Status.RELEASED);
    }

    private Result stopWaiting(Command.StopWaiting c) {
        Lock lock = locks.get(c.lock());
        Claim claim = new Claim(c.session(), c.request());
        if (lock != null && lock.holder.equals(claim)) return Result.granted(lock.token);       // the grant came just before
        if (lock != null && lock.waiters.remove(claim)) {
            waiting--;
            sessions.get(c.session()).locks.remove(c.lock());
            emit(Type.WAIT_ENDED, c.lock(), claim, 0);
        }
        return Result.of(Status.WAIT_ENDED);
    }

    private void free(String name, Lock lock, Type why) {
        emit(why, name, lock.holder, lock.token);
        Claim next = lock.waiters.poll();
        if (next == null) {
            locks.remove(name);
        } else {
            waiting--;
            grant(name, lock, next);                            // exactly one waiter wakes up, not all of them
        }
    }

    private Result end(Session s, Type why) {
        for (String name : List.copyOf(s.locks)) {
            Lock lock = locks.get(name);
            if (lock.holder.session.equals(s.id)) {
                free(name, lock, why);
            } else {
                lock.waiters.removeIf(w -> {
                    if (!w.session.equals(s.id)) return false;
                    waiting--;
                    emit(Type.WAIT_ENDED, name, w, 0);
                    return true;
                });
            }
        }
        sessions.remove(s.id);
        return Result.of(Status.OK);
    }

    private void emit(Type type, String lock, Claim claim, long token) {
        events.accept(new LockEvent(++lastEvent, type, lock, claim.session, sessions.get(claim.session).owner, claim.request, token));
    }

    // ---------------------------------------------------------------- reading

    public Session session(String id) {
        return sessions.get(id);
    }

    public Collection<Session> sessions() {
        return Collections.unmodifiableCollection(sessions.values());
    }

    /** The lock, or null if nobody holds it. */
    public LockView lock(String name) {
        Lock l = locks.get(name);
        return l == null ? null : new LockView(name, l.holder.session, sessions.get(l.holder.session).owner, l.token, l.waiters.size());
    }

    public List<LockView> locks(String prefix, int max) {
        List<LockView> found = new ArrayList<>();
        for (String name : locks.tailMap(prefix, true).keySet()) {
            if (!name.startsWith(prefix) || found.size() == max) break;
            found.add(lock(name));
        }
        return found;
    }

    public int heldLocks() {
        return locks.size();
    }

    public int waiting() {
        return waiting;
    }

    public long lastToken() {
        return lastToken;
    }

    public long lastEvent() {
        return lastEvent;
    }

    // ---------------------------------------------------------------- snapshot

    @Override
    public byte[] snapshot() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(1);                                                       // format
            out.writeLong(lastToken);
            out.writeLong(lastEvent);
            out.writeInt(sessions.size());
            for (Session s : sessions.values()) {
                out.writeUTF(s.id);
                out.writeUTF(s.principal);
                out.writeUTF(s.owner);
                out.writeInt(s.ttlMs);
                out.writeLong(s.lastRequest);
            }
            out.writeInt(locks.size());
            for (Map.Entry<String, Lock> e : locks.entrySet()) {
                Lock l = e.getValue();
                out.writeUTF(e.getKey());
                out.writeUTF(l.holder.session);
                out.writeLong(l.holder.request);
                out.writeLong(l.token);
                out.writeInt(l.waiters.size());
                for (Claim w : l.waiters) {
                    out.writeUTF(w.session);
                    out.writeLong(w.request);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    @Override
    public void restore(byte[] state) {
        sessions.clear();
        locks.clear();
        waiting = 0;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(state))) {
            int format = in.readByte();
            if (format != 1) throw new IllegalStateException("unknown snapshot format " + format);
            lastToken = in.readLong();
            lastEvent = in.readLong();
            for (int n = in.readInt(); n > 0; n--) {
                Session s = new Session(in.readUTF(), in.readUTF(), in.readUTF(), in.readInt());
                s.lastRequest = in.readLong();
                sessions.put(s.id, s);
            }
            for (int n = in.readInt(); n > 0; n--) {
                String name = in.readUTF();
                Lock l = new Lock();
                l.holder = new Claim(in.readUTF(), in.readLong());
                l.token = in.readLong();
                sessions.get(l.holder.session).locks.add(name);
                for (int w = in.readInt(); w > 0; w--) {
                    Claim c = new Claim(in.readUTF(), in.readLong());
                    l.waiters.add(c);
                    sessions.get(c.session).locks.add(name);
                    waiting++;
                }
                locks.put(name, l);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
