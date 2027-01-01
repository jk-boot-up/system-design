package com.jkbootup.maps.core.route;

import java.util.Arrays;

/** The scratch memory of one search direction: distance and the edge we came by. Only what was touched is cleared, so a short trip stays cheap. */
final class Labels {
    static final int INFINITE = Integer.MAX_VALUE;
    final int[] distance, by;
    final IndexedHeap heap;
    private int[] touched = new int[256];
    private int count;

    Labels(int nodes) {
        distance = new int[nodes];
        by = new int[nodes];
        heap = new IndexedHeap(nodes);
        Arrays.fill(distance, INFINITE);
    }

    void label(int v, int d, int edge) {
        if (distance[v] == INFINITE) {
            if (count == touched.length) touched = Arrays.copyOf(touched, count * 2);
            touched[count++] = v;
        }
        distance[v] = d;
        by[v] = edge;
    }

    void clear() {
        for (int i = 0; i < count; i++) distance[touched[i]] = INFINITE;
        count = 0;
        heap.clear();
    }
}
