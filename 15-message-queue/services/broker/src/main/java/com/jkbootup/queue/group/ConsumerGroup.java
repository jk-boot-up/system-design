package com.jkbootup.queue.group;

import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.record.TopicPartition;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The members of one consumer group and who reads what. Pure state, no clock and no network: the time comes in with every call.
 *
 * <p>Two separate facts are kept. The <b>target</b> says who should read a partition; it changes at once when a member comes or goes. The
 * <b>owner</b> says who may be reading it now. A partition gets a new owner only after the old one has said that it stopped, or has been silent
 * for a whole session. All other members keep reading in the meantime: nobody waits for a "stop the world" round.
 *
 * <p>The invariant: a partition never has two owners. A member counts everything as its own from the moment the answer that granted it arrives
 * until it has really stopped, and it stops by itself when it cannot reach the coordinator for a session.
 */
public final class ConsumerGroup {

    private static final class Member {
        Set<String> topics;
        long heard;
    }

    /** @param assigned what the member may read now; it must stop reading everything else */
    public record Grant(long generation, List<TopicPartition> assigned) {}

    public record Description(long generation, boolean settled, Map<String, List<TopicPartition>> members) {}

    private final long sessionMs;
    private final long firstAssignmentAt;
    private final Map<String, Member> members = new TreeMap<>();
    private final Map<TopicPartition, String> owners = new HashMap<>();
    private Map<String, Set<TopicPartition>> target = Map.of();
    private Collection<TopicPartition> partitions = Set.of();
    private long generation;

    /**
     * @param firstAssignmentAt after a change of coordinator the new one does not know who still reads. It grants nothing before this time, by
     *                          when every old member has either been told to stop or has stopped by itself.
     * @param firstGeneration   larger than every generation of an earlier coordinator
     */
    public ConsumerGroup(long sessionMs, long firstAssignmentAt, long firstGeneration) {
        this.sessionMs = sessionMs;
        this.firstAssignmentAt = firstAssignmentAt;
        this.generation = firstGeneration;
    }

    /**
     * @param joining true in the first heartbeat of a member
     * @param holding everything the member may still be reading
     * @param all     the partitions that exist now, for all topics
     */
    public Grant heartbeat(String memberId, boolean joining, Set<String> topics, Set<TopicPartition> holding, Collection<TopicPartition> all, long now) {
        expire(now);
        Member m = members.get(memberId);
        if (m == null) {
            if (!joining) throw new QueueException(ErrorCode.UNKNOWN_MEMBER, memberId + " is not in the group (any more)");
            m = new Member();
            members.put(memberId, m);
        }
        m.heard = now;
        boolean changed = !topics.equals(m.topics) || !Set.copyOf(all).equals(Set.copyOf(partitions)) || !target.containsKey(memberId);
        m.topics = topics;
        partitions = Set.copyOf(all);
        if (changed) retarget();

        // What the member no longer holds, and should not have, is free.
        Set<TopicPartition> wanted = target.get(memberId);
        owners.entrySet().removeIf(e -> e.getValue().equals(memberId) && !holding.contains(e.getKey()) && !wanted.contains(e.getKey()));
        if (now >= firstAssignmentAt) for (TopicPartition p : wanted) owners.putIfAbsent(p, memberId);
        return new Grant(generation, wanted.stream().filter(p -> memberId.equals(owners.get(p))).toList());
    }

    public void leave(String memberId) {
        if (members.remove(memberId) != null) {
            owners.values().removeIf(memberId::equals);
            retarget();
        }
    }

    public void expire(long now) {
        var silent = members.entrySet().stream().filter(e -> now - e.getValue().heard > sessionMs).map(Map.Entry::getKey).toList();
        silent.forEach(this::leave);
    }

    /** A position may be saved only by the member that owns the partition: a member that was away too long must not move the group back. */
    public void checkOwner(String memberId, Collection<TopicPartition> of, long now) {
        expire(now);
        if (!members.containsKey(memberId)) throw new QueueException(ErrorCode.UNKNOWN_MEMBER, memberId + " is not in the group (any more)");
        for (TopicPartition p : of) if (!memberId.equals(owners.get(p))) throw new QueueException(ErrorCode.NOT_OWNER, p + " belongs to " + owners.get(p));
    }

    private void retarget() {
        var wishes = new TreeMap<String, Set<String>>();
        members.forEach((id, m) -> wishes.put(id, m.topics));
        target = StickyAssignor.assign(wishes, partitions, target);
        generation++;
    }

    Set<String> topics() {
        var out = new HashSet<String>();
        members.values().forEach(m -> out.addAll(m.topics));
        return out;
    }

    public boolean isEmpty() { return members.isEmpty(); }

    public long generation() { return generation; }

    public Description describe() {
        var out = new TreeMap<String, List<TopicPartition>>();
        members.keySet().forEach(id -> out.put(id, new TreeSet<>(owners.entrySet().stream().filter(e -> e.getValue().equals(id)).map(Map.Entry::getKey).toList()).stream().toList()));
        boolean settled = target.entrySet().stream().allMatch(e -> new HashSet<>(out.getOrDefault(e.getKey(), List.of())).equals(e.getValue()));
        return new Description(generation, settled, out);
    }
}
