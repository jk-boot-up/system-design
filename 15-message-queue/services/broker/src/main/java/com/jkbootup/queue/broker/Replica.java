package com.jkbootup.queue.broker;

import com.jkbootup.queue.cluster.ClusterView.PartitionState;
import com.jkbootup.queue.log.LogSlice;
import com.jkbootup.queue.log.OffsetOutOfRangeException;
import com.jkbootup.queue.log.PartitionLog;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.record.Batch;
import com.jkbootup.queue.record.CorruptBatchException;
import com.jkbootup.queue.record.TopicPartition;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One partition as this broker sees it: its log and its part in the replication, as leader or follower.
 *
 * <p>The <b>high watermark</b> is the offset up to which every in-sync replica has the log. Everything below is committed: consumers may see it and
 * no clean change of leader can lose it. The leader learns how far a follower is from the offset the follower asks for next: "send me 1,000"
 * means "I have everything before 1,000". No separate confirmation is needed.
 *
 * <p>While a change of the in-sync set is on its way to the controller, the leader waits for the members of <em>both</em> sets. The controller may
 * already have accepted the change and could elect from either set, so only messages on both are safe.
 */
final class Replica {
    private static final Logger log = LoggerFactory.getLogger(Replica.class);

    /** Asks the controller for another in-sync set. The answer comes back through {@link #inSyncAnswered}. */
    interface InSyncChanger {
        void request(Replica replica, PartitionState seen, List<Integer> wanted, Map<Integer, Long> incarnations);
    }

    record Settings(int brokerId, boolean flushEveryAppend, long maxLagMs) {}

    record Produced(long baseOffset, boolean duplicate) {}

    private static final class Follower {
        long end = -1;                                      // unknown until its first fetch
        long incarnation;
        long caughtUpAt;
        long fetchedAt;
        long endAtFetch;
    }

    private record Waiter(CompletableFuture<Produced> answer, Produced value) {}

    final TopicPartition id;
    final PartitionLog data;
    private final int minInSync;
    private final Settings settings;
    private final Clock clock;
    private final InSyncChanger changer;
    private final ReentrantLock lock = new ReentrantLock();
    private final Set<Signal> listeners = ConcurrentHashMap.newKeySet();
    private final Map<Integer, Follower> followers = new HashMap<>();
    private final TreeMap<Long, List<Waiter>> waiters = new TreeMap<>();
    private volatile PartitionState state;                  // null until the first view arrives
    private Set<Integer> askedInSync;                       // a change that the controller has not answered yet
    private long epochStart;
    private volatile long highWatermark;

    Replica(TopicPartition id, PartitionLog data, int minInSync, long savedHighWatermark, Settings settings, Clock clock, InSyncChanger changer) {
        this.id = id;
        this.data = data;
        this.minInSync = minInSync;
        this.settings = settings;
        this.clock = clock;
        this.changer = changer;
        this.highWatermark = Math.max(data.start(), Math.min(savedHighWatermark, data.end()));
    }

    PartitionState state() { return state; }
    long highWatermark() { return highWatermark; }
    boolean isLeader() { PartitionState s = state; return s != null && s.leader() == settings.brokerId; }
    boolean isFollower() { PartitionState s = state; return s != null && s.leader() >= 0 && s.leader() != settings.brokerId; }

    void listen(Signal s) { listeners.add(s); }
    void unlisten(Signal s) { listeners.remove(s); }
    private void news() { for (Signal s : listeners) s.raise(); }

    // ---------- change of role ----------

    enum Role { UNCHANGED, LEADER, FOLLOWER, OFFLINE }

    /** Takes over what the controller decided. Older decisions are ignored: views can arrive out of order. */
    Role apply(PartitionState now) {
        List<Waiter> failed = List.of();
        Role role;
        lock.lock();
        try {
            PartitionState old = state;
            if (old != null && now.version() <= old.version()) return Role.UNCHANGED;
            state = now;
            askedInSync = null;
            if (old != null && old.leaderEpoch() == now.leaderEpoch()) {
                advance();                                  // the same leader with another in-sync set
                return Role.UNCHANGED;
            }
            followers.clear();
            failed = waiters.values().stream().flatMap(List::stream).toList();
            waiters.clear();
            if (now.leader() == settings.brokerId) {
                data.beginEpoch(now.leaderEpoch());
                epochStart = data.end();
                long time = clock.millis();
                for (int r : now.replicas()) if (r != settings.brokerId) {
                    var f = new Follower();
                    f.caughtUpAt = time;                    // a fair chance to report before it is called slow
                    followers.put(r, f);
                }
                advance();
                role = Role.LEADER;
            } else {
                role = now.leader() < 0 ? Role.OFFLINE : Role.FOLLOWER;
            }
        } finally {
            lock.unlock();
        }
        for (Waiter w : failed) w.answer.completeExceptionally(new QueueException(ErrorCode.NOT_LEADER, id + " has a new leader"));
        news();
        return role;
    }

    private PartitionState leading(int epoch) {
        PartitionState s = state;
        if (s == null || s.leader() != settings.brokerId) throw new QueueException(ErrorCode.NOT_LEADER, "leader of " + id + " is " + (s == null ? "unknown" : s.leader()));
        if (epoch >= 0 && epoch != s.leaderEpoch()) throw new QueueException(ErrorCode.STALE_EPOCH, id + " is in epoch " + s.leaderEpoch() + ", not " + epoch);
        return s;
    }

    // ---------- leader: messages from producers ----------

    /**
     * @param acks 0 or 1: done when the leader has the batch; -1: done when every in-sync replica has it
     */
    CompletableFuture<Produced> produce(ByteBuffer batch, int acks) {
        var answer = new CompletableFuture<Produced>();
        Batch verified;
        try {
            verified = PartitionLog.verified(batch);        // before the lock
        } catch (CorruptBatchException e) {
            throw new QueueException(ErrorCode.CORRUPT_BATCH, e.getMessage());
        }
        long next;
        lock.lock();
        try {
            PartitionState s = leading(-1);
            // Checked before the append: a refused message must not turn up later.
            if (acks == -1 && s.inSync().size() < minInSync) throw new QueueException(ErrorCode.NOT_ENOUGH_REPLICAS, id + " has " + s.inSync().size() + " in-sync replicas, needs " + minInSync);
            PartitionLog.Appended a;
            try {
                a = data.appendAsLeader(verified, s.leaderEpoch());
            } catch (PartitionLog.OutOfOrderSequenceException e) {
                throw new QueueException(ErrorCode.OUT_OF_ORDER_SEQUENCE, id + " " + e.getMessage());
            }
            next = a.lastOffset() + 1;
            var value = new Produced(a.baseOffset(), a.duplicate());
            if (acks == -1) waiters.computeIfAbsent(next, k -> new ArrayList<>(1)).add(new Waiter(answer, value));
            else answer.complete(value);
            if (!settings.flushEveryAppend) advance();
        } finally {
            lock.unlock();
        }
        news();                                             // followers waiting for data
        if (settings.flushEveryAppend) {
            data.flushTo(next);                             // outside the lock, so that waiting producers share one flush
            lock.lock();
            try {
                advance();
            } finally {
                lock.unlock();
            }
        }
        return answer;
    }

    private Set<Integer> mustHave() {
        if (askedInSync == null) return Set.copyOf(state.inSync());
        var both = new HashSet<>(state.inSync());
        both.addAll(askedInSync);
        return both;
    }

    /** Moves the high watermark as far as the slowest in-sync replica allows and answers the producers that waited for it. */
    private void advance() {
        if (!isLeader()) return;
        long lowest = settings.flushEveryAppend ? data.flushed() : data.end();
        for (int r : mustHave()) if (r != settings.brokerId) lowest = Math.min(lowest, followers.get(r).end);
        if (lowest > highWatermark) {
            highWatermark = lowest;
            news();
        }
        while (!waiters.isEmpty() && waiters.firstKey() <= highWatermark) {
            boolean enough = state.inSync().size() >= minInSync;
            for (Waiter w : waiters.pollFirstEntry().getValue()) {
                // Completed on another thread: what the caller chained to it must not run under this lock.
                if (enough) w.answer.completeAsync(() -> w.value);
                else Thread.startVirtualThread(() -> w.answer.completeExceptionally(new QueueException(ErrorCode.NOT_ENOUGH_REPLICAS_AFTER_APPEND, id + " lost in-sync replicas while the message waited")));
            }
        }
    }

    // ---------- leader: readers ----------

    /** @param diverged when not null, the follower must first cut its log there */
    record Fetched(LogSlice slice, long highWatermark, long logStart, PartitionLog.EpochEnd diverged) {}

    /** Consumers see only committed messages. An offset between the high watermark and the end is not an error: a new leader may still be catching up. */
    Fetched readCommitted(long offset, int maxBytes) {
        leading(-1);
        long hw = highWatermark;
        if (offset > hw && offset <= data.end()) return new Fetched(LogSlice.EMPTY, hw, data.start(), null);
        return new Fetched(read(offset, maxBytes, hw), hw, data.start(), null);
    }

    private LogSlice read(long offset, int maxBytes, long upTo) {
        try {
            return data.read(offset, maxBytes, upTo);
        } catch (OffsetOutOfRangeException e) {
            throw new QueueException(ErrorCode.OFFSET_OUT_OF_RANGE, id + " " + e.getMessage());
        }
    }

    Fetched readAsReplica(int replica, long incarnation, int epoch, long offset, int lastEpoch, int maxBytes) {
        lock.lock();
        try {
            PartitionState s = leading(epoch);
            Follower f = followers.get(replica);
            if (f == null) throw new QueueException(ErrorCode.INVALID_REQUEST, replica + " is not a replica of " + id);
            if (offset < data.start()) throw new QueueException(ErrorCode.OFFSET_OUT_OF_RANGE, id + " starts at " + data.start());
            if (lastEpoch >= 0) {
                PartitionLog.EpochEnd mine = data.endOfEpoch(lastEpoch);
                if (mine.epoch() != lastEpoch || mine.endOffset() < offset) return new Fetched(LogSlice.EMPTY, highWatermark, data.start(), mine);
            }
            LogSlice slice = read(offset, maxBytes, data.end());
            // The request itself is the confirmation of everything before the offset.
            long now = clock.millis();
            if (offset >= data.end()) f.caughtUpAt = now;
            else if (offset >= f.endAtFetch && f.fetchedAt > 0) f.caughtUpAt = Math.max(f.caughtUpAt, f.fetchedAt);     // it has all that existed at its last fetch
            f.end = offset;
            f.incarnation = incarnation;
            f.fetchedAt = now;
            f.endAtFetch = data.end();
            if (!s.inSync().contains(replica) && askedInSync == null && offset >= highWatermark && offset >= epochStart) {
                var wanted = new TreeSet<>(s.inSync());
                wanted.add(replica);
                askFor(s, wanted);
            }
            advance();
            return new Fetched(slice, highWatermark, data.start(), null);
        } finally {
            lock.unlock();
        }
    }

    /** Called regularly on the leader: a follower that has not caught up for too long leaves the in-sync set, so that producers can go on without it. */
    void dropSlowFollowers() {
        lock.lock();
        try {
            if (!isLeader() || askedInSync != null) return;
            PartitionState s = state;
            long now = clock.millis();
            var wanted = new TreeSet<>(s.inSync());
            wanted.removeIf(r -> r != settings.brokerId && now - followers.get(r).caughtUpAt > settings.maxLagMs && followers.get(r).end < data.end());
            if (wanted.size() < s.inSync().size()) askFor(s, wanted);
        } finally {
            lock.unlock();
        }
    }

    private void askFor(PartitionState seen, Set<Integer> wanted) {
        askedInSync = Set.copyOf(wanted);
        var incarnations = new HashMap<Integer, Long>();
        for (int r : wanted) incarnations.put(r, r == settings.brokerId ? 0L : followers.get(r).incarnation);
        changer.request(this, seen, List.copyOf(wanted), incarnations);
    }

    /** @param now the valid state from the controller; null when the change turned out to be impossible to deliver */
    void inSyncAnswered(PartitionState seen, PartitionState now) {
        lock.lock();
        try {
            if (now != null && now.version() == seen.version() && state.version() == seen.version()) askedInSync = null;     // refused, nothing changed
        } finally {
            lock.unlock();
        }
        if (now != null && now.leaderEpoch() == seen.leaderEpoch()) apply(now);        // a new epoch comes with the next view, together with the roles
    }

    // ---------- follower ----------

    /** Where the next fetch starts. Null when this broker does not follow in this epoch any more. */
    record Position(int epoch, long offset, int lastEpoch) {}

    Position position() {
        lock.lock();
        try {
            return isFollower() ? new Position(state.leaderEpoch(), data.end(), data.latestEpoch()) : null;
        } finally {
            lock.unlock();
        }
    }

    /** Takes over what the leader sent. The epoch is checked under the lock: an answer that was on the way during a change of leader is dropped. */
    void append(int epoch, long asked, ByteBuffer batches, long leaderHighWatermark, long leaderStart) {
        lock.lock();
        try {
            if (!isFollower() || state.leaderEpoch() != epoch || data.end() != asked) return;
            if (batches.hasRemaining()) data.appendAsFollower(batches);
            if (settings.flushEveryAppend) data.flushTo(data.end());        // before the next fetch, because that says "I have it"
            highWatermark = Math.max(highWatermark, Math.min(leaderHighWatermark, data.end()));
            data.deleteBefore(leaderStart);
        } finally {
            lock.unlock();
        }
    }

    /** Cuts what the leader does not have: the end of the last epoch that both know, in the shorter of the two logs. */
    void diverged(int epoch, PartitionLog.EpochEnd leaders) {
        lock.lock();
        try {
            if (!isFollower() || state.leaderEpoch() != epoch) return;
            long to = Math.min(leaders.endOffset(), data.endOfEpoch(leaders.epoch()).endOffset());
            if (to < highWatermark) log.error("{} cuts committed messages: {} is below the high watermark {}", id, to, highWatermark);
            if (to < data.end()) log.info("{} cuts {} messages from offset {} that the leader of epoch {} does not have", id, data.end() - to, to, epoch);
            data.truncateTo(to);
            highWatermark = Math.min(highWatermark, data.end());
        } finally {
            lock.unlock();
        }
    }

    /** The leader has already deleted what comes next: start again at its first offset. */
    void restartAt(int epoch, long leaderStart) {
        lock.lock();
        try {
            if (!isFollower() || state.leaderEpoch() != epoch) return;
            log.warn("{} starts again at offset {}", id, leaderStart);
            data.resetTo(leaderStart);
            highWatermark = leaderStart;
        } finally {
            lock.unlock();
        }
    }
}
