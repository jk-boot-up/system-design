package com.jkbootup.maps.core.route;

import java.util.Arrays;

/** A growing list of ints without boxing. */
public final class IntList {
    private int[] a;
    private int size;

    public IntList() { this(16); }
    public IntList(int capacity) { a = new int[Math.max(1, capacity)]; }

    public void add(int v) {
        if (size == a.length) a = Arrays.copyOf(a, size * 2);
        a[size++] = v;
    }

    public int get(int i) { return a[i]; }
    public void set(int i, int v) { a[i] = v; }
    public int size() { return size; }
    public void clear() { size = 0; }
    public int pop() { return a[--size]; }
    public void removeSwap(int i) { a[i] = a[--size]; }
    public int[] toArray() { return Arrays.copyOf(a, size); }

    public void reverse() {
        for (int i = 0, j = size - 1; i < j; i++, j--) { int t = a[i]; a[i] = a[j]; a[j] = t; }
    }
}
