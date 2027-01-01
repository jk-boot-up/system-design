package com.jkbootup.maps.core.route;

import com.jkbootup.maps.core.city.RoadGraph;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A contraction hierarchy in two halves. The first half, this class, depends only on the map: an order from {@link NestedDissection}, and every
 * shortcut that any weights could ever need. It takes seconds and is done when the map changes. The second half, {@link #customize}, fills in
 * the travel times for the traffic of this minute; it only runs over the triangles of the first half and takes milliseconds.
 *
 * All node numbers inside are ranks: node 0 is the least important junction.
 */
public final class CustomizableHierarchy {
    private final RoadGraph g;
    public final NestedDissection dissection;
    private final int[] rank;           // junction to rank
    private final int[] order;          // rank to junction
    /** Arcs to higher ranks, sorted: arc a of node v leads to upTo[a], for a in upHead[v] .. upHead[v+1]-1. One arc serves both directions. */
    private final int[] upHead, upTo;
    private final int[] arcFrom;
    /** The parent in the elimination tree: the lowest higher neighbour, or -1 at the top. Everything a climb can reach lies on the way to the root. */
    private final int[] parent;
    private final int height;
    private final int[] edgeArc;        // road to arc; the sign bit says the road leads down

    private CustomizableHierarchy(RoadGraph g) {
        this.g = g;
        this.dissection = NestedDissection.of(g);
        this.order = dissection.order;
        this.rank = new int[g.nodes];
        for (int r = 0; r < g.nodes; r++) rank[order[r]] = r;

        // Upper neighbours as given by the roads, then the fill: taking out v joins all its upper neighbours with each other. It is enough
        // to hand them to the lowest of them, the parent, which passes them on in its turn.
        int[][] up = new int[g.nodes][];
        int[] count = new int[g.nodes];
        for (int e = 0; e < g.edges; e++) count[Math.min(rank[g.from[e]], rank[g.to[e]])]++;
        for (int v = 0; v < g.nodes; v++) up[v] = new int[count[v]];
        for (int e = 0; e < g.edges; e++) {
            int a = rank[g.from[e]], b = rank[g.to[e]], lo = Math.min(a, b);
            up[lo][--count[lo]] = Math.max(a, b);
        }
        for (int[] u : up) Arrays.sort(u);
        parent = new int[g.nodes];
        upHead = new int[g.nodes + 1];
        for (int v = 0; v < g.nodes; v++) {
            up[v] = distinct(up[v]);
            parent[v] = up[v].length == 0 ? -1 : up[v][0];
            if (up[v].length > 1) up[parent[v]] = union(up[parent[v]], up[v]);
            upHead[v + 1] = upHead[v] + up[v].length;
        }
        upTo = new int[upHead[g.nodes]];
        arcFrom = new int[upTo.length];
        for (int v = 0; v < g.nodes; v++) {
            System.arraycopy(up[v], 0, upTo, upHead[v], up[v].length);
            Arrays.fill(arcFrom, upHead[v], upHead[v + 1], v);
        }
        edgeArc = new int[g.edges];
        for (int e = 0; e < g.edges; e++) {
            int a = rank[g.from[e]], b = rank[g.to[e]];
            int arc = Arrays.binarySearch(upTo, upHead[Math.min(a, b)], upHead[Math.min(a, b) + 1], Math.max(a, b));
            edgeArc[e] = a < b ? arc : ~arc;
        }
        height = longestClimb();
    }

    public static CustomizableHierarchy build(RoadGraph g) { return new CustomizableHierarchy(g); }

    public int arcs() { return upTo.length; }

    /** The number of junctions on the longest way to the root: the most work a climb can ever do. */
    public int height() { return height; }

    private int longestClimb() {
        int[] depth = new int[parent.length];
        int max = 0;
        for (int v = parent.length - 1; v >= 0; v--) max = Math.max(max, depth[v] = parent[v] < 0 ? 1 : depth[parent[v]] + 1);
        return max;
    }

    private static int[] distinct(int[] a) {
        int n = 0;
        for (int i = 0; i < a.length; i++) if (i == 0 || a[i] != a[i - 1]) a[n++] = a[i];
        return n == a.length ? a : Arrays.copyOf(a, n);
    }

    /** The sorted union of a and b without b's lowest element, which is the parent itself. */
    private static int[] union(int[] a, int[] b) {
        int[] r = new int[a.length + b.length - 1];
        int i = 0, k = 1, n = 0;
        while (i < a.length || k < b.length) {
            int v = k == b.length || i < a.length && a[i] <= b[k] ? a[i++] : b[k++];
            if (n == 0 || r[n - 1] != v) r[n++] = v;
        }
        return n == r.length ? r : Arrays.copyOf(r, n);
    }

    /** Fills in travel times. The result is immutable and may be used by any number of threads while the next one is being made. */
    public Metric customize(int[] weights) {
        return new Metric(weights);
    }

    /** Where a trip may start or end: one or two junctions, each with the time it takes to get there. The point itself is usually in the middle of a road. */
    public record Seeds(int[] junctions, int[] millis) {
        public static Seeds at(int junction) { return new Seeds(new int[] {junction}, new int[] {0}); }
    }

    /** The hierarchy with the travel times of one moment. */
    public final class Metric {
        public final int[] weights;
        /** up[a]: from the lower end of arc a to the higher one. down[a]: the way back. */
        private final int[] up, down;
        /** How that time is made: ~road, or the rank of the junction in the middle of the triangle. */
        private final int[] upVia, downVia;

        private Metric(int[] weights) {
            this.weights = weights;
            int n = upTo.length;
            up = new int[n];
            down = new int[n];
            upVia = new int[n];
            downVia = new int[n];
            Arrays.fill(up, RoadGraph.CLOSED);
            Arrays.fill(down, RoadGraph.CLOSED);
            for (int e = 0; e < weights.length; e++) {
                int a = edgeArc[e];
                if (a >= 0) { if (weights[e] < up[a]) { up[a] = weights[e]; upVia[a] = ~e; } }
                else if (weights[e] < down[~a]) { down[~a] = weights[e]; downVia[~a] = ~e; }
            }
            // From the bottom up: when v is reached, all triangles below its arcs are done, so its arcs are final. They may shorten the
            // arc between any two of its upper neighbours u < w: u, down to v, up to w.
            for (int v = 0; v + 1 < upHead.length; v++) {
                int end = upHead[v + 1];
                for (int p = upHead[v]; p < end; p++) {
                    int u = upTo[p], vu = up[p], uv = down[p], r = upHead[u];
                    if (vu >= RoadGraph.CLOSED && uv >= RoadGraph.CLOSED) continue;
                    for (int q = p + 1; q < end; q++, r++) {
                        int w = upTo[q];
                        while (upTo[r] != w) r++;           // both lists are sorted, and u is joined to every upper neighbour of v
                        int there = uv + up[q], back = down[q] + vu;
                        if (there < up[r]) { up[r] = there; upVia[r] = v; }
                        if (back < down[r]) { down[r] = back; downVia[r] = v; }
                    }
                }
            }
        }

        public CustomizableHierarchy hierarchy() { return CustomizableHierarchy.this; }

        /** One arc in terms of junctions: lower and higher end, milliseconds both ways, and the junction in the middle of the upward way or -1. */
        record Arc(int low, int high, int upward, int downward, int middle) {}

        /** All arcs from the least important junction upwards; for tests and for explaining. */
        List<Arc> arcs() {
            List<Arc> l = new ArrayList<>();
            for (int a = 0; a < upTo.length; a++) l.add(new Arc(order[arcFrom[a]], order[upTo[a]], up[a], down[a], upVia[a] < 0 || up[a] >= RoadGraph.CLOSED ? -1 : order[upVia[a]]));
            return l;
        }

        /** A router for one thread. It needs no queue: a climb simply follows the parents to the root. */
        public Query query() { return new Query(new Climb(g.nodes), new Climb(g.nodes)); }

        /** A router that reuses the memory of another one; used to go from the traffic of one minute to that of the next. */
        public Query query(Query old) { return new Query(old.forward, old.backward); }

        public final class Query implements Router {
            private static final double SLOWEST_ALTERNATIVE = 1.3;
            private final Climb forward, backward;

            private Query(Climb forward, Climb backward) {
                this.forward = forward;
                this.backward = backward;
            }

            @Override public String name() { return "cch"; }

            @Override public SearchResult route(int source, int target, boolean trace) {
                return route(Seeds.at(source), Seeds.at(target), trace);
            }

            public SearchResult route(Seeds source, Seeds target, boolean trace) {
                List<SearchResult> r = search(source, target, trace, 0);
                return r.getFirst();
            }

            /**
             * The fastest path, then up to {@code alternatives} others that are different enough to be worth showing. The candidates cost nothing
             * extra: both climbs already know the best way through every junction they share.
             */
            public List<SearchResult> search(Seeds source, Seeds target, boolean trace, int alternatives) {
                try {
                    int best = RoadGraph.CLOSED, meet = -1;
                    IntList shared = new IntList();
                    forward.start(source);
                    backward.start(target);
                    // Both climbs go up side by side, always the one at the lower junction. Where they stand on the same junction, a way is
                    // found; from then on a junction that is already farther than the best way (or than the slowest alternative worth
                    // showing) is passed without looking at its arcs. The arcs of the big separators at the top are most of the work.
                    for (int f = forward.next(), b = backward.next(); f != Climb.DONE || b != Climb.DONE; f = forward.next(), b = backward.next()) {
                        if (f == b) {
                            int d = forward.distance[f] + backward.distance[f];
                            if (d < best) { best = d; meet = f; }
                            if (alternatives > 0 && d < RoadGraph.CLOSED) shared.add(f);
                        }
                        int bound = alternatives > 0 ? (int) Math.min(RoadGraph.CLOSED, best * SLOWEST_ALTERNATIVE) : best;
                        if (f <= b) forward.step(up, bound);
                        if (b <= f) backward.step(down, bound);
                    }
                    int settled = forward.opened.size() + backward.opened.size();
                    int[] touched = trace ? touched(settled) : SearchResult.NONE;
                    if (meet < 0) return List.of(SearchResult.unreachable(settled, touched));
                    List<SearchResult> found = new ArrayList<>();
                    found.add(new SearchResult(best, path(meet), settled, touched));
                    if (alternatives > 0) addAlternatives(found, shared, best, alternatives, settled);
                    return found;
                } finally {
                    forward.clear();
                    backward.clear();
                }
            }

            /** Accepts at most 30 % more time and at most 70 % of the way in common with a path that is already shown, and no loops. */
            private void addAlternatives(List<SearchResult> found, IntList shared, int best, int wanted, int settled) {
                long[] byTime = new long[shared.size()];
                int n = 0;
                for (int i = 0; i < shared.size(); i++) {
                    int v = shared.get(i), d = forward.distance[v] + backward.distance[v];
                    if (d < best * SLOWEST_ALTERNATIVE) byTime[n++] = (long) d << 32 | v;
                }
                Arrays.sort(byTime, 0, n);
                for (int i = 0, tried = 0; i < n && found.size() <= wanted && tried < 60; i++) {
                    int d = (int) (byTime[i] >>> 32), v = (int) byTime[i];
                    tried++;
                    int[] edges = path(v);
                    boolean fine = noLoop(edges);
                    for (SearchResult other : found) fine = fine && overlap(edges, other.edges()) <= 0.7;
                    if (fine) found.add(new SearchResult(d, edges, settled, SearchResult.NONE));
                }
            }

            private boolean noLoop(int[] edges) {
                java.util.BitSet seen = new java.util.BitSet(g.nodes);
                for (int e : edges) {
                    if (seen.get(g.to[e])) return false;
                    seen.set(g.from[e]);
                }
                return true;
            }

            private double overlap(int[] a, int[] b) {
                java.util.BitSet in = new java.util.BitSet(g.edges);
                for (int e : b) in.set(e);
                double all = 0, common = 0;
                for (int e : a) { all += weights[e]; if (in.get(e)) common += weights[e]; }
                return all == 0 ? 1 : common / all;
            }

            private int[] touched(int settled) {
                int[] t = new int[settled];
                int n = 0;
                for (Climb c : new Climb[] {forward, backward}) for (int i = 0; i < c.opened.size(); i++) t[n++] = order[c.opened.get(i)];
                return t;
            }

            private int[] path(int meet) {
                IntList climb = new IntList(), edges = new IntList(256);
                for (int v = meet; forward.by[v] >= 0; v = arcFrom[forward.by[v]]) climb.add(forward.by[v]);
                for (int i = climb.size() - 1; i >= 0; i--) unpack(climb.get(i), true, edges);
                for (int v = meet; backward.by[v] >= 0; v = arcFrom[backward.by[v]]) unpack(backward.by[v], false, edges);
                return edges.toArray();
            }

            /** Replaces shortcuts by the two sides of their triangle until only roads are left. */
            private void unpack(int arc, boolean upward, IntList edges) {
                int via = upward ? upVia[arc] : downVia[arc];
                if (via < 0) { edges.add(~via); return; }
                int lo = arcFrom[arc], hi = upTo[arc];
                int toLo = arcBetween(via, lo), toHi = arcBetween(via, hi);
                unpack(upward ? toLo : toHi, false, edges);
                unpack(upward ? toHi : toLo, true, edges);
            }
        }

        private int arcBetween(int low, int high) { return Arrays.binarySearch(upTo, upHead[low], upHead[low + 1], high); }
    }

    /** One climb from a start to the root, over all ancestors in order of rank. */
    private final class Climb {
        final int[] distance, by;
        static final int DONE = Integer.MAX_VALUE;
        /** Every junction on the way, to be cleared afterwards, and those whose arcs were looked at. */
        final int[] visited;
        final IntList opened = new IntList(256);
        int count;
        private int a, b;

        Climb(int nodes) {
            distance = new int[nodes];
            by = new int[nodes];
            visited = new int[2 * (height + 1)];
            Arrays.fill(distance, RoadGraph.CLOSED);
        }

        void start(Seeds seeds) {
            a = b = DONE;
            for (int i = 0; i < seeds.junctions().length; i++) {
                int v = rank[seeds.junctions()[i]];
                if (seeds.millis()[i] < distance[v]) { distance[v] = seeds.millis()[i]; by[v] = -1; }
                if (i == 0) a = v; else if (v != a) b = v;
            }
        }

        /** Two starts climb together, always the lower one next, until their ways join. After that there is one way to the root. */
        int next() { return Math.min(a, b); }

        void step(int[] weight, int bound) {
            if (b < a) { int t = a; a = b; b = t; }
            int v = a, d = distance[v];
            visited[count++] = v;
            if (d < bound) {
                opened.add(v);
                for (int k = upHead[v]; k < upHead[v + 1]; k++) {
                    int w = upTo[k], nd = d + weight[k];
                    if (nd < distance[w]) { distance[w] = nd; by[w] = k; }
                }
            }
            a = parent[v] < 0 ? DONE : parent[v];
            if (a == b) b = DONE;
        }

        void clear() {
            for (int i = 0; i < count; i++) distance[visited[i]] = RoadGraph.CLOSED;
            count = 0;
            opened.clear();
        }
    }
}
