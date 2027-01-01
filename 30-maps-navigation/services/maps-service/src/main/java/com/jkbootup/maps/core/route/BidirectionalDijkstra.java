package com.jkbootup.maps.core.route;

import com.jkbootup.maps.core.city.RoadGraph;

/** Two searches, one from each end. Two circles of half the radius cover half the area of one big circle: the saving is a factor of about two, not more. */
public final class BidirectionalDijkstra implements Router {
    private final RoadGraph g;
    private final int[] weights;
    private final Labels forward, backward;

    public BidirectionalDijkstra(RoadGraph g, int[] weights) {
        this.g = g;
        this.weights = weights;
        this.forward = new Labels(g.nodes);
        this.backward = new Labels(g.nodes);
    }

    @Override public String name() { return "bidirectional"; }

    @Override public SearchResult route(int source, int target, boolean trace) {
        IntList touched = trace ? new IntList(1024) : null;
        int settled = 0, best = Labels.INFINITE, meet = -1;
        try {
            forward.label(source, 0, -1);
            forward.heap.put(source, 0);
            backward.label(target, 0, -1);
            backward.heap.put(target, 0);
            if (source == target) return new SearchResult(0, SearchResult.NONE, 1, SearchResult.NONE);
            // The first junction reached from both ends is not always on the fastest path. Only when the two smallest keys together
            // cannot beat the best meeting so far is that meeting final.
            while (!forward.heap.isEmpty() && !backward.heap.isEmpty() && (long) forward.heap.minKey() + backward.heap.minKey() < best) {
                boolean f = forward.heap.minKey() <= backward.heap.minKey();
                Labels mine = f ? forward : backward, other = f ? backward : forward;
                int v = mine.heap.pop(), d = mine.distance[v];
                settled++;
                if (trace) touched.add(v);
                int lo = f ? g.head[v] : g.inHead[v], hi = f ? g.head[v + 1] : g.inHead[v + 1];
                for (int k = lo; k < hi; k++) {
                    int e = f ? k : g.inEdge[k];
                    if (weights[e] >= RoadGraph.CLOSED) continue;
                    int w = f ? g.to[e] : g.from[e], nd = d + weights[e];
                    if (nd >= mine.distance[w]) continue;
                    mine.label(w, nd, e);
                    mine.heap.put(w, nd);
                    if (other.distance[w] != Labels.INFINITE && nd + other.distance[w] < best) { best = nd + other.distance[w]; meet = w; }
                }
            }
            int[] t = trace ? touched.toArray() : SearchResult.NONE;
            if (meet < 0) return SearchResult.unreachable(settled, t);
            IntList edges = new IntList();
            for (int v = meet; v != source; v = g.from[forward.by[v]]) edges.add(forward.by[v]);
            edges.reverse();
            for (int v = meet; v != target; v = g.to[backward.by[v]]) edges.add(backward.by[v]);
            return new SearchResult(best, edges.toArray(), settled, t);
        } finally {
            forward.clear();
            backward.clear();
        }
    }
}
