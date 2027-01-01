package com.jkbootup.maps.core.city;

import java.util.Arrays;

/**
 * A directed road graph in compressed sparse rows: the outgoing edges of node v are the ids head[v] .. head[v+1]-1.
 * Plain arrays instead of node and edge objects, because a search touches thousands of edges and an object per edge would cost
 * a cache miss and about 40 bytes of overhead each. The graph never changes after it is built; traffic lives in separate weight arrays.
 */
public final class RoadGraph {
    /** The weight of a road that cannot be used. Two of them still fit in an int, so searches need no overflow check. */
    public static final int CLOSED = 1 << 29;

    public final int nodes, edges;
    /** Position in metres east and north of the city's centre. */
    public final float[] x, y;
    public final int[] head, from, to;
    public final float[] metres;
    public final byte[] roadClass;
    public final int[] name;
    /** The edge that goes the other way along the same street, or -1 on a one-way street. */
    public final int[] twin;
    /** Incoming edges: the edge ids inEdge[inHead[v]] .. inEdge[inHead[v+1]-1] end in v. */
    public final int[] inHead, inEdge;
    public final String[] names;
    public final Projection projection;

    public RoadGraph(float[] x, float[] y, int[] from, int[] to, byte[] roadClass, int[] name, String[] names, Projection projection) {
        this.nodes = x.length;
        this.edges = from.length;
        this.x = x;
        this.y = y;
        this.names = names;
        this.projection = projection;
        this.from = new int[edges];
        this.to = new int[edges];
        this.metres = new float[edges];
        this.roadClass = new byte[edges];
        this.name = new int[edges];
        this.head = new int[nodes + 1];
        for (int f : from) head[f + 1]++;
        for (int v = 0; v < nodes; v++) head[v + 1] += head[v];
        int[] next = Arrays.copyOf(head, nodes);
        for (int e = 0; e < edges; e++) {
            int k = next[from[e]]++;
            this.from[k] = from[e];
            this.to[k] = to[e];
            this.roadClass[k] = roadClass[e];
            this.name[k] = name[e];
            this.metres[k] = (float) Math.max(1, Math.hypot(x[from[e]] - x[to[e]], y[from[e]] - y[to[e]]));
        }
        inHead = new int[nodes + 1];
        inEdge = new int[edges];
        for (int t : this.to) inHead[t + 1]++;
        for (int v = 0; v < nodes; v++) inHead[v + 1] += inHead[v];
        next = Arrays.copyOf(inHead, nodes);
        for (int e = 0; e < edges; e++) inEdge[next[this.to[e]]++] = e;
        twin = new int[edges];
        for (int e = 0; e < edges; e++) twin[e] = find(this.to[e], this.from[e]);
    }

    /** The edge from a to b, or -1. A junction has at most a handful of edges, so a scan beats any map. */
    public int find(int a, int b) {
        for (int e = head[a]; e < head[a + 1]; e++) if (to[e] == b) return e;
        return -1;
    }

    public RoadClass classOf(int edge) {
        return RoadClass.of(roadClass[edge]);
    }

    public String nameOf(int edge) {
        return names[name[edge]];
    }

    public double distance(int a, int b) {
        return Math.hypot(x[a] - x[b], y[a] - y[b]);
    }

    /** Milliseconds to drive an edge at a speed. Rounded up, so that A*'s straight-line estimate can never be too high. */
    public int travelMillis(int edge, double kmh) {
        return kmh <= 0 ? CLOSED : (int) Math.min(CLOSED, Math.ceil(metres[edge] * 3600 / kmh));
    }

    public int[] freeFlowWeights() {
        int[] w = new int[edges];
        for (int e = 0; e < edges; e++) w[e] = travelMillis(e, classOf(e).freeKmh);
        return w;
    }

    public int nearestNode(double px, double py) {
        int best = 0;
        double d = Double.MAX_VALUE;
        for (int v = 0; v < nodes; v++) {
            double q = (x[v] - px) * (x[v] - px) + (y[v] - py) * (y[v] - py);
            if (q < d) { d = q; best = v; }
        }
        return best;
    }
}
