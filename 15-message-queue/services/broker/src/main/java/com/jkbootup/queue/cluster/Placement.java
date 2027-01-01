package com.jkbootup.queue.cluster;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides which brokers hold the replicas of a new topic. Goals, in this order: no broker twice in one partition; replicas of a partition in
 * as many zones as possible; every broker leads, and holds, about the same number of partitions.
 */
final class Placement {

    private Placement() {}

    record Candidate(int id, String zone) {}

    /** @param shift rotates the start, so that many topics with one partition do not all land on the same broker */
    static List<List<Integer>> assign(List<Candidate> brokers, int partitions, int replicationFactor, int shift) {
        if (brokers.size() < replicationFactor) throw new IllegalArgumentException(replicationFactor + " replicas need as many brokers, " + brokers.size() + " are alive");
        List<Candidate> ring = alternatingZones(brokers);
        int n = ring.size();
        long zones = ring.stream().map(Candidate::zone).distinct().count();
        var out = new ArrayList<List<Integer>>();
        for (int p = 0; p < partitions; p++) {
            int first = Math.floorMod(p + shift, n);
            // After each full turn the followers move on by one, so the load of a dead broker spreads over all others.
            int extra = n > 2 ? p / n % (n - 1) : 0;
            var chosen = new ArrayList<Integer>(List.of(ring.get(first).id()));
            var usedZones = new HashSet<String>(List.of(ring.get(first).zone()));
            for (int pass = 0; pass < 2 && chosen.size() < replicationFactor; pass++) {
                for (int k = 0; k < n - 1 && chosen.size() < replicationFactor; k++) {
                    Candidate c = ring.get((first + 1 + (k + extra) % (n - 1)) % n);
                    if (chosen.contains(c.id())) continue;
                    boolean newZone = !usedZones.contains(c.zone());
                    if (pass == 0 && !newZone && usedZones.size() < zones) continue;
                    chosen.add(c.id());
                    usedZones.add(c.zone());
                }
            }
            out.add(List.copyOf(chosen));
        }
        return out;
    }

    /** a1 b1 c1 a2 b2 c2: neighbours in the ring are in different zones. */
    private static List<Candidate> alternatingZones(List<Candidate> brokers) {
        Map<String, List<Candidate>> byZone = new LinkedHashMap<>();
        brokers.stream().sorted(java.util.Comparator.comparing(Candidate::zone).thenComparing(Candidate::id))
                .forEach(b -> byZone.computeIfAbsent(b.zone(), z -> new ArrayList<>()).add(b));
        var out = new ArrayList<Candidate>();
        for (int i = 0; out.size() < brokers.size(); i++) for (var zone : byZone.values()) if (i < zone.size()) out.add(zone.get(i));
        return out;
    }
}
