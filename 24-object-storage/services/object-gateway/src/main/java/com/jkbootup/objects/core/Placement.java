package com.jkbootup.objects.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Chooses the nodes of a stripe by weighted rendezvous hashing: every node draws a score from the stripe's name and its own number, and the best scores
 * win. No table is kept, all gateways agree, and a new node takes over exactly the share of stripes for which it now scores best.
 *
 * <p>The zones bound the damage: no zone gets more shards than the code can lose, as long as enough zones are alive. With too few zones the bound gives
 * way, because an object with a weaker spread is better than a refused write; {@link Choice#spread} tells the caller.
 */
public final class Placement {
    public record Node(int id, String zone, double weight) {}

    /** {@code nodes} in shard order; {@code spares} are the next best, for a node that fails during the write. */
    public record Choice(List<Node> nodes, List<Node> spares, boolean spread) {}

    private Placement() {}

    public static Choice choose(UUID blob, int stripe, List<Node> alive, int shards, int maxPerZone) {
        return choose(blob, stripe, alive, shards, maxPerZone, Set.of(), List.of());
    }

    /** With {@code exclude}d nodes and shards that already lie in {@code occupied} zones: what a repair asks for. */
    public static Choice choose(UUID blob, int stripe, List<Node> alive, int shards, int maxPerZone, Set<Integer> exclude, List<String> occupied) {
        List<Node> ranked = alive.stream().filter(n -> !exclude.contains(n.id()))
                .sorted(Comparator.comparingDouble((Node n) -> -score(blob, stripe, n)).thenComparingInt(Node::id)).toList();
        Map<String, Integer> used = new HashMap<>();
        for (String z : occupied) used.merge(z, 1, Integer::sum);
        List<Node> chosen = new ArrayList<>(), rest = new ArrayList<>();
        for (Node n : ranked) {
            if (chosen.size() < shards && used.getOrDefault(n.zone(), 0) < maxPerZone) {
                chosen.add(n);
                used.merge(n.zone(), 1, Integer::sum);
            } else {
                rest.add(n);
            }
        }
        boolean spread = chosen.size() == Math.min(shards, ranked.size());
        while (chosen.size() < shards && !rest.isEmpty()) chosen.add(rest.removeFirst());
        return new Choice(List.copyOf(chosen), List.copyOf(rest), spread);
    }

    /** -weight / ln(u) for an even u between 0 and 1: a node of double weight wins double the stripes. */
    static double score(UUID blob, int stripe, Node n) {
        long h = mix(blob.getMostSignificantBits() ^ mix(blob.getLeastSignificantBits() + stripe * 0x9E3779B97F4A7C15L) ^ mix(n.id() * 0xD6E8FEB86659FD93L));
        double u = ((h >>> 11) + 0.5) * 0x1.0p-53;
        return -n.weight() / Math.log(u);
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
