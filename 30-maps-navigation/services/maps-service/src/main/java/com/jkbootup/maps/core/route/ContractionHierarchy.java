package com.jkbootup.maps.core.route;

import com.jkbootup.maps.core.city.RoadGraph;

import java.util.Arrays;

/**
 * The classic contraction hierarchy. Junctions are removed from the least to the most important; where the fastest way between two neighbours
 * ran through the removed junction, a shortcut takes its place. A query then only climbs: from the start and from the target to more
 * important junctions, and the two climbs meet at the top.
 *
 * The order and the shortcuts depend on the weights ("a detour is cheaper, so no shortcut here"), so new traffic means doing all of this again.
 * {@link CustomizableHierarchy} exists to avoid exactly that.
 */
public final class ContractionHierarchy {
    /** A witness search gives up after this many junctions. Giving up only adds a needless shortcut, never a wrong answer. */
    private static final int WITNESS_LIMIT = 80;

    private final RoadGraph g;
    private final int[] rank;
    // All arcs, original and shortcut. child1 < 0: an original edge with id ~child1. Otherwise the arcs child1 then child2.
    private int[] arcFrom, arcTo, arcWeight, child1, child2;
    private int arcs;
    private int shortcuts;
    private final int[] upHead, upArc, downHead, downArc;   // climbing from the start: arcs to higher ranks; from the target: arcs coming from higher ranks

    private ContractionHierarchy(RoadGraph g, int[] weights) {
        this.g = g;
        this.rank = new int[g.nodes];
        int capacity = g.edges * 3;
        arcFrom = new int[capacity];
        arcTo = new int[capacity];
        arcWeight = new int[capacity];
        child1 = new int[capacity];
        child2 = new int[capacity];
        IntList[] out = new IntList[g.nodes], in = new IntList[g.nodes];
        for (int v = 0; v < g.nodes; v++) { out[v] = new IntList(6); in[v] = new IntList(6); }
        for (int e = 0; e < g.edges; e++) if (weights[e] < RoadGraph.CLOSED) connect(out, in, g.from[e], g.to[e], weights[e], ~e, -1);
        boolean[] kept = contractAll(out, in);

        upHead = new int[g.nodes + 1];
        downHead = new int[g.nodes + 1];
        for (int a = 0; a < arcs; a++) if (kept[a]) if (rank[arcTo[a]] > rank[arcFrom[a]]) upHead[arcFrom[a] + 1]++; else downHead[arcTo[a] + 1]++;
        for (int v = 0; v < g.nodes; v++) { upHead[v + 1] += upHead[v]; downHead[v + 1] += downHead[v]; }
        upArc = new int[upHead[g.nodes]];
        downArc = new int[downHead[g.nodes]];
        int[] u = Arrays.copyOf(upHead, g.nodes), d = Arrays.copyOf(downHead, g.nodes);
        for (int a = 0; a < arcs; a++) if (kept[a]) if (rank[arcTo[a]] > rank[arcFrom[a]]) upArc[u[arcFrom[a]]++] = a; else downArc[d[arcTo[a]]++] = a;
    }

    public static ContractionHierarchy build(RoadGraph g, int[] weights) { return new ContractionHierarchy(g, weights); }

    public int shortcuts() { return shortcuts; }

    // ---------- preprocessing ----------

    /** Adds an arc, or replaces a slower one between the same two junctions. */
    private void connect(IntList[] out, IntList[] in, int from, int to, int weight, int c1, int c2) {
        IntList o = out[from];
        for (int i = 0; i < o.size(); i++) {
            int a = o.get(i);
            if (arcTo[a] != to) continue;
            if (arcWeight[a] <= weight) return;
            o.removeSwap(i);
            IntList n = in[to];
            for (int k = 0; k < n.size(); k++) if (n.get(k) == a) { n.removeSwap(k); break; }
            break;
        }
        if (arcs == arcFrom.length) {
            int c = arcs * 2;
            arcFrom = Arrays.copyOf(arcFrom, c); arcTo = Arrays.copyOf(arcTo, c); arcWeight = Arrays.copyOf(arcWeight, c);
            child1 = Arrays.copyOf(child1, c); child2 = Arrays.copyOf(child2, c);
        }
        arcFrom[arcs] = from; arcTo[arcs] = to; arcWeight[arcs] = weight; child1[arcs] = c1; child2[arcs] = c2;
        o.add(arcs);
        in[to].add(arcs++);
        if (c2 >= 0) shortcuts++;
    }

    private boolean[] contractAll(IntList[] out, IntList[] in) {
        Labels witness = new Labels(g.nodes);
        IndexedHeap order = new IndexedHeap(g.nodes);
        int[] level = new int[g.nodes];
        for (int v = 0; v < g.nodes; v++) order.put(v, priority(v, out, in, witness, level));
        IntList keptArcs = new IntList(g.edges * 2);
        int next = 0;
        while (!order.isEmpty()) {
            int v = order.pop();
            // Priorities grow stale as neighbours disappear. Look again, and put the junction back when it is no longer the cheapest.
            int now = priority(v, out, in, witness, level);
            if (now > order.minKey()) { order.put(v, now); continue; }
            contract(v, out, in, witness, true);
            rank[v] = next++;
            // The arcs of v at this moment all lead to junctions of higher rank: they are the search graph. Detach v from the rest.
            for (int i = 0; i < out[v].size(); i++) { int a = out[v].get(i); keptArcs.add(a); remove(in[arcTo[a]], a); level[arcTo[a]] = Math.max(level[arcTo[a]], level[v] + 1); }
            for (int i = 0; i < in[v].size(); i++) { int a = in[v].get(i); keptArcs.add(a); remove(out[arcFrom[a]], a); level[arcFrom[a]] = Math.max(level[arcFrom[a]], level[v] + 1); }
        }
        boolean[] kept = new boolean[arcs];
        for (int i = 0; i < keptArcs.size(); i++) kept[keptArcs.get(i)] = true;
        return kept;
    }

    private static void remove(IntList l, int a) {
        for (int i = 0; i < l.size(); i++) if (l.get(i) == a) { l.removeSwap(i); return; }
    }

    /** Few new shortcuts for many removed arcs is good; the level spreads the removals evenly over the map, which keeps climbs short. */
    private int priority(int v, IntList[] out, IntList[] in, Labels witness, int[] level) {
        int added = contract(v, out, in, witness, false);
        return 4 * added - 2 * (out[v].size() + in[v].size()) + 2 * level[v] + 1000;
    }

    /** Counts, or really adds, the shortcuts that the removal of v needs. */
    private int contract(int v, IntList[] out, IntList[] in, Labels witness, boolean apply) {
        int added = 0, longestOut = 0;
        IntList o = out[v], n = in[v];
        for (int i = 0; i < o.size(); i++) longestOut = Math.max(longestOut, arcWeight[o.get(i)]);
        for (int i = 0; i < n.size(); i++) {
            int a = n.get(i), u = arcFrom[a];
            witnessSearch(u, v, arcWeight[a] + longestOut, out, witness);
            for (int k = 0; k < o.size(); k++) {
                int b = o.get(k), w = arcTo[b], via = arcWeight[a] + arcWeight[b];
                if (w == u || witness.distance[w] <= via) continue;
                added++;
                if (apply) connect(out, in, u, w, via, a, b);
            }
            witness.clear();
        }
        return added;
    }

    private void witnessSearch(int source, int without, int limit, IntList[] out, Labels l) {
        l.label(source, 0, -1);
        l.heap.put(source, 0);
        for (int settled = 0; settled < WITNESS_LIMIT && !l.heap.isEmpty() && l.heap.minKey() <= limit; settled++) {
            int v = l.heap.pop(), d = l.distance[v];
            IntList o = out[v];
            for (int i = 0; i < o.size(); i++) {
                int a = o.get(i), w = arcTo[a], nd = d + arcWeight[a];
                if (w == without || nd >= l.distance[w]) continue;
                l.label(w, nd, a);
                l.heap.put(w, nd);
            }
        }
    }

    // ---------- query ----------

    /** A router for one thread. */
    public Router router() { return new Query(); }

    private final class Query implements Router {
        private final Labels forward = new Labels(g.nodes), backward = new Labels(g.nodes);

        @Override public String name() { return "ch"; }

        @Override public SearchResult route(int source, int target, boolean trace) {
            IntList touched = trace ? new IntList(256) : null;
            int settled = 0, best = Labels.INFINITE, meet = -1;
            try {
                forward.label(source, 0, -1);
                forward.heap.put(source, 0);
                backward.label(target, 0, -1);
                backward.heap.put(target, 0);
                // Each side stops on its own, once its smallest key cannot improve the best meeting. The sum rule of the plain two-way
                // search would be wrong here, because each side sees only upward arcs.
                while (Math.min(forward.heap.minKey(), backward.heap.minKey()) < best) {
                    boolean f = forward.heap.minKey() <= backward.heap.minKey();
                    Labels mine = f ? forward : backward, other = f ? backward : forward;
                    int v = mine.heap.pop(), d = mine.distance[v];
                    settled++;
                    if (trace) touched.add(v);
                    if (other.distance[v] != Labels.INFINITE && d + other.distance[v] < best) { best = d + other.distance[v]; meet = v; }
                    if (stalled(v, d, mine, f)) continue;
                    int[] head = f ? upHead : downHead, list = f ? upArc : downArc;
                    for (int k = head[v]; k < head[v + 1]; k++) {
                        int a = list[k], w = f ? arcTo[a] : arcFrom[a], nd = d + arcWeight[a];
                        if (nd >= mine.distance[w]) continue;
                        mine.label(w, nd, a);
                        mine.heap.put(w, nd);
                    }
                }
                int[] t = trace ? touched.toArray() : SearchResult.NONE;
                if (meet < 0) return SearchResult.unreachable(settled, t);
                IntList up = new IntList(), edges = new IntList(256);
                for (int v = meet; v != source; v = arcFrom[forward.by[v]]) up.add(forward.by[v]);
                for (int i = up.size() - 1; i >= 0; i--) unpack(up.get(i), edges);
                for (int v = meet; v != target; v = arcTo[backward.by[v]]) unpack(backward.by[v], edges);
                return new SearchResult(best, edges.toArray(), settled, t);
            } finally {
                forward.clear();
                backward.clear();
            }
        }

        /** True when a more important junction already offers a faster way down to v: then v is not on a fastest path and need not be expanded. */
        private boolean stalled(int v, int d, Labels mine, boolean f) {
            int[] head = f ? downHead : upHead, list = f ? downArc : upArc;
            for (int k = head[v]; k < head[v + 1]; k++) {
                int a = list[k], w = f ? arcFrom[a] : arcTo[a];
                if (mine.distance[w] != Labels.INFINITE && mine.distance[w] + arcWeight[a] < d) return true;
            }
            return false;
        }

        private void unpack(int arc, IntList edges) {
            IntList stack = new IntList();
            stack.add(arc);
            while (stack.size() > 0) {
                int a = stack.pop();
                if (child1[a] < 0) edges.add(~child1[a]);
                else { stack.add(child2[a]); stack.add(child1[a]); }
            }
        }
    }
}
