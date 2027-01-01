package com.jkbootup.metrics.index;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Operations on sorted lists of series numbers. Every selector is answered with these three. */
public final class Postings {
    public static final int[] NONE = new int[0];

    private Postings() {
    }

    /**
     * Members of both lists. Walks the short list and gallops through the long one: {@code job="api"} may name 50 000 series and
     * {@code __name__="up"} only 40, and then about 40 × log2 steps are enough.
     */
    public static int[] intersect(int[] a, int[] b) {
        if (a.length > b.length) return intersect(b, a);
        int[] out = new int[a.length];
        int n = 0, j = 0;
        for (int x : a) {
            int step = 1;
            while (j + step < b.length && b[j + step] < x) step <<= 1;
            int hi = Math.min(b.length, j + step + 1);
            int at = Arrays.binarySearch(b, j, hi, x);
            if (at >= 0) {
                out[n++] = x;
                j = at + 1;
            } else j = -at - 1;
            if (j >= b.length) break;
        }
        return n == out.length ? out : Arrays.copyOf(out, n);
    }

    public static int[] union(int[] a, int[] b) {
        if (a.length == 0) return b;
        if (b.length == 0) return a;
        int[] out = new int[a.length + b.length];
        int i = 0, j = 0, n = 0;
        while (i < a.length || j < b.length) {
            if (j == b.length || i < a.length && a[i] < b[j]) out[n++] = a[i++];
            else if (i == a.length || b[j] < a[i]) out[n++] = b[j++];
            else {
                out[n++] = a[i++];
                j++;
            }
        }
        return n == out.length ? out : Arrays.copyOf(out, n);
    }

    /** Lists are merged like a tournament: n lists cost log2(n) passes over the data, not n. */
    public static int[] union(List<int[]> lists) {
        if (lists.isEmpty()) return NONE;
        while (lists.size() > 1) {
            List<int[]> next = new ArrayList<>();
            for (int i = 0; i < lists.size(); i += 2) next.add(i + 1 < lists.size() ? union(lists.get(i), lists.get(i + 1)) : lists.get(i));
            lists = next;
        }
        return lists.getFirst();
    }

    /** Members of {@code a} that are not in {@code b}. */
    public static int[] subtract(int[] a, int[] b) {
        if (a.length == 0 || b.length == 0) return a;
        int[] out = new int[a.length];
        int n = 0, j = 0;
        for (int x : a) {
            while (j < b.length && b[j] < x) j++;
            if (j == b.length || b[j] != x) out[n++] = x;
        }
        return n == out.length ? out : Arrays.copyOf(out, n);
    }
}
