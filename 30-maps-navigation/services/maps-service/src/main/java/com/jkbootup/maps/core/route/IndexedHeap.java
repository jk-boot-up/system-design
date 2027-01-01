package com.jkbootup.maps.core.route;

import java.util.Arrays;

/**
 * A binary heap of node numbers ordered by an int key, with decrease-key. It knows where each node sits, so a node is in the heap at most
 * once and the heap stays small. {@code java.util.PriorityQueue} would need an object per entry and would collect outdated duplicates.
 */
final class IndexedHeap {
    private final int[] position;     // place in the heap, -1 when absent
    private int[] node = new int[64], key = new int[64];
    private int size;

    IndexedHeap(int nodes) {
        position = new int[nodes];
        Arrays.fill(position, -1);
    }

    boolean isEmpty() { return size == 0; }
    int minKey() { return size == 0 ? Integer.MAX_VALUE : key[0]; }
    boolean contains(int v) { return position[v] >= 0; }

    /** Inserts the node, or changes its key in either direction. */
    void put(int v, int k) {
        int p = position[v];
        if (p < 0) {
            if (size == node.length) { node = Arrays.copyOf(node, size * 2); key = Arrays.copyOf(key, size * 2); }
            up(size++, v, k);
        } else if (k < key[p]) up(p, v, k);
        else if (k > key[p]) down(p, v, k);
    }

    int pop() {
        int top = node[0];
        position[top] = -1;
        if (--size > 0) down(0, node[size], key[size]);
        return top;
    }

    void clear() {
        for (int i = 0; i < size; i++) position[node[i]] = -1;
        size = 0;
    }

    private void up(int p, int v, int k) {
        while (p > 0) {
            int q = (p - 1) >>> 1;
            if (key[q] <= k) break;
            set(p, node[q], key[q]);
            p = q;
        }
        set(p, v, k);
    }

    private void down(int p, int v, int k) {
        while (true) {
            int c = 2 * p + 1;
            if (c >= size) break;
            if (c + 1 < size && key[c + 1] < key[c]) c++;
            if (key[c] >= k) break;
            set(p, node[c], key[c]);
            p = c;
        }
        set(p, v, k);
    }

    private void set(int p, int v, int k) { node[p] = v; key[p] = k; position[v] = p; }
}
