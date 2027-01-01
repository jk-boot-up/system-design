package com.jkbootup.maps.core.route;

import com.jkbootup.maps.core.city.RoadGraph;

/** Shortest ways in metres from one junction to everything within a small limit: the many tiny searches of map matching. Reused, one per thread. */
public final class LocalSearch {
    private final RoadGraph g;
    private final Labels labels;
    private int source;

    public LocalSearch(RoadGraph g) {
        this.g = g;
        this.labels = new Labels(g.nodes);
    }

    public void from(int junction, double limitMetres) {
        labels.clear();
        source = junction;
        labels.label(junction, 0, -1);
        labels.heap.put(junction, 0);
        int limit = (int) (limitMetres * 10);
        while (!labels.heap.isEmpty() && labels.heap.minKey() <= limit) {
            int v = labels.heap.pop(), d = labels.distance[v];
            for (int e = g.head[v]; e < g.head[v + 1]; e++) {
                int nd = d + (int) (g.metres[e] * 10);
                if (nd <= limit && nd < labels.distance[g.to[e]]) { labels.label(g.to[e], nd, e); labels.heap.put(g.to[e], nd); }
            }
        }
    }

    public double metresTo(int junction) {
        return labels.distance[junction] == Labels.INFINITE ? Double.POSITIVE_INFINITY : labels.distance[junction] / 10.0;
    }

    public int[] pathTo(int junction) {
        IntList l = new IntList(4);
        for (int v = junction; v != source; v = g.from[labels.by[v]]) l.add(labels.by[v]);
        l.reverse();
        return l.toArray();
    }
}
