package com.jkbootup.maps.core.route;

import com.jkbootup.maps.core.city.RoadClass;
import com.jkbootup.maps.core.city.RoadGraph;

/**
 * Dijkstra's search, and A* as the same loop with an estimate of the way that is left. With the estimate at zero it settles junctions in rings
 * around the start; with "straight line at the highest speed anywhere" it leans towards the target. The estimate never exceeds the truth
 * and never drops faster than an edge costs, so a settled junction is final in both.
 *
 * Not safe for several threads: the labels are reused. Create one per thread.
 */
public final class Dijkstra implements Router {
    private final RoadGraph g;
    private final int[] weights;
    private final boolean aStar;
    private final Labels labels;

    private Dijkstra(RoadGraph g, int[] weights, boolean aStar) {
        this.g = g;
        this.weights = weights;
        this.aStar = aStar;
        this.labels = new Labels(g.nodes);
    }

    public static Dijkstra plain(RoadGraph g, int[] weights) { return new Dijkstra(g, weights, false); }
    public static Dijkstra aStar(RoadGraph g, int[] weights) { return new Dijkstra(g, weights, true); }

    @Override public String name() { return aStar ? "astar" : "dijkstra"; }

    private int estimate(int v, int target) {
        // Rounded down: the estimate may be too low, never too high.
        return aStar ? (int) (g.distance(v, target) * 3600 / RoadClass.MAX_KMH) : 0;
    }

    @Override public SearchResult route(int source, int target, boolean trace) {
        IntList touched = trace ? new IntList(1024) : null;
        int settled = 0;
        try {
            labels.label(source, 0, -1);
            labels.heap.put(source, estimate(source, target));
            while (!labels.heap.isEmpty()) {
                int v = labels.heap.pop();
                settled++;
                if (trace) touched.add(v);
                if (v == target) return new SearchResult(labels.distance[v], path(source, target), settled, trace ? touched.toArray() : SearchResult.NONE);
                int d = labels.distance[v];
                for (int e = g.head[v]; e < g.head[v + 1]; e++) {
                    if (weights[e] >= RoadGraph.CLOSED) continue;
                    int w = g.to[e], nd = d + weights[e];
                    if (nd < labels.distance[w]) {
                        labels.label(w, nd, e);
                        labels.heap.put(w, nd + estimate(w, target));
                    }
                }
            }
            return SearchResult.unreachable(settled, trace ? touched.toArray() : SearchResult.NONE);
        } finally {
            labels.clear();
        }
    }

    private int[] path(int source, int target) {
        IntList edges = new IntList();
        for (int v = target; v != source; v = g.from[labels.by[v]]) edges.add(labels.by[v]);
        edges.reverse();
        return edges.toArray();
    }
}
