package com.jkbootup.queue.group;

import com.jkbootup.queue.record.TopicPartition;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Decides which member should read which partition. Two goals: the shares differ as little as possible, and as few partitions as possible move,
 * because a moved partition costs its new reader a cold start and may repeat messages.
 */
final class StickyAssignor {

    private StickyAssignor() {}

    /**
     * @param members  member → topics it wants
     * @param all      all partitions of all topics
     * @param previous the last target; what is still valid is kept
     */
    static Map<String, Set<TopicPartition>> assign(Map<String, Set<String>> members, Collection<TopicPartition> all, Map<String, Set<TopicPartition>> previous) {
        var out = new TreeMap<String, Set<TopicPartition>>();
        members.keySet().forEach(m -> out.put(m, new TreeSet<>()));
        var free = new TreeSet<>(all);
        // Keep what a member already has.
        members.forEach((m, topics) -> {
            for (TopicPartition p : previous.getOrDefault(m, Set.of())) if (topics.contains(p.topic()) && free.remove(p)) out.get(m).add(p);
        });
        // Give free partitions to the member with the smallest share.
        for (TopicPartition p : free) smallest(out, members, p.topic()).ifPresent(m -> out.get(m).add(p));
        // Move single partitions from large to small shares while that makes the shares more equal.
        for (boolean moved = true; moved; ) {
            moved = false;
            List<String> bySize = new ArrayList<>(out.keySet());
            bySize.sort(Comparator.comparingInt((String m) -> -out.get(m).size()).thenComparing(m -> m));
            search:
            for (String from : bySize) for (TopicPartition p : new ArrayList<>(out.get(from)).reversed()) {
                var to = smallest(out, members, p.topic());
                if (to.isPresent() && out.get(from).size() - out.get(to.get()).size() >= 2) {
                    out.get(from).remove(p);
                    out.get(to.get()).add(p);
                    moved = true;
                    break search;
                }
            }
        }
        return out;
    }

    private static java.util.Optional<String> smallest(Map<String, Set<TopicPartition>> shares, Map<String, Set<String>> members, String topic) {
        return shares.keySet().stream().filter(m -> members.get(m).contains(topic)).min(Comparator.comparingInt((String m) -> shares.get(m).size()).thenComparing(m -> m));
    }

    static Set<TopicPartition> union(Collection<Set<TopicPartition>> sets) {
        var out = new HashSet<TopicPartition>();
        sets.forEach(out::addAll);
        return out;
    }
}
