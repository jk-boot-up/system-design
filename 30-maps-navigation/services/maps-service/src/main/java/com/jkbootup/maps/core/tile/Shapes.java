package com.jkbootup.maps.core.tile;

import com.jkbootup.maps.core.route.IntList;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The geometry that tiles need: fewer points for far views, and cutting at the tile's edge. Points are x, y, x, y ... */
final class Shapes {
    private Shapes() {}

    /** Douglas and Peucker: keep the point that lies farthest from the straight line, as long as it lies farther than the tolerance. */
    static double[] simplify(double[] p, double tolerance) {
        int n = p.length / 2;
        if (n < 3) return p;
        boolean[] keep = new boolean[n];
        keep[0] = keep[n - 1] = true;
        IntList stack = new IntList();
        stack.add(0);
        stack.add(n - 1);
        while (stack.size() > 0) {
            int b = stack.pop(), a = stack.pop(), far = -1;
            double most = tolerance;
            for (int i = a + 1; i < b; i++) {
                double d = distance(p, i, a, b);
                if (d > most) { most = d; far = i; }
            }
            if (far < 0) continue;
            keep[far] = true;
            stack.add(a); stack.add(far);
            stack.add(far); stack.add(b);
        }
        double[] r = new double[2 * n];
        int k = 0;
        for (int i = 0; i < n; i++) if (keep[i]) { r[k++] = p[2 * i]; r[k++] = p[2 * i + 1]; }
        return Arrays.copyOf(r, k);
    }

    private static double distance(double[] p, int i, int a, int b) {
        double ax = p[2 * a], ay = p[2 * a + 1], dx = p[2 * b] - ax, dy = p[2 * b + 1] - ay, px = p[2 * i] - ax, py = p[2 * i + 1] - ay;
        double l = dx * dx + dy * dy, t = l == 0 ? 0 : Math.max(0, Math.min(1, (px * dx + py * dy) / l));
        return Math.hypot(px - t * dx, py - t * dy);
    }

    /** Cuts a line to the box; it may fall into several pieces. */
    static List<int[]> clipLine(double[] p, double lo, double hi) {
        List<int[]> pieces = new ArrayList<>();
        IntList current = new IntList();
        for (int i = 0; i + 3 < p.length; i += 2) {
            double x0 = p[i], y0 = p[i + 1], dx = p[i + 2] - x0, dy = p[i + 3] - y0, t0 = 0, t1 = 1;
            double[][] sides = {{-dx, x0 - lo}, {dx, hi - x0}, {-dy, y0 - lo}, {dy, hi - y0}};
            boolean outside = false;
            for (double[] s : sides) {
                if (s[0] == 0) { if (s[1] < 0) outside = true; }
                else if (s[0] < 0) t0 = Math.max(t0, s[1] / s[0]);
                else t1 = Math.min(t1, s[1] / s[0]);
            }
            if (outside || t0 > t1) { finish(current, pieces); continue; }
            if (t0 > 0) finish(current, pieces);
            if (current.size() == 0) add(current, x0 + t0 * dx, y0 + t0 * dy);
            add(current, x0 + t1 * dx, y0 + t1 * dy);
            if (t1 < 1) finish(current, pieces);
        }
        finish(current, pieces);
        return pieces;
    }

    private static void add(IntList l, double x, double y) {
        int a = (int) Math.round(x), b = (int) Math.round(y), n = l.size();
        if (n >= 2 && l.get(n - 2) == a && l.get(n - 1) == b) return;
        l.add(a);
        l.add(b);
    }

    private static void finish(IntList l, List<int[]> pieces) {
        if (l.size() >= 4) pieces.add(l.toArray());
        l.clear();
    }

    /** Sutherland and Hodgman: cut the outline at one side of the box after the other. Returns null when nothing is left. */
    static int[] clipRing(double[] p, double lo, double hi) {
        for (int side = 0; side < 4 && p.length >= 6; side++) {
            double[] r = new double[p.length * 2 + 4];
            int k = 0;
            for (int i = 0; i < p.length; i += 2) {
                int j = (i + 2) % p.length;
                double a = inside(p[i], p[i + 1], side, lo, hi), b = inside(p[j], p[j + 1], side, lo, hi);
                if (a >= 0) { r[k++] = p[i]; r[k++] = p[i + 1]; }
                if (a >= 0 != b >= 0) { double t = a / (a - b); r[k++] = p[i] + t * (p[j] - p[i]); r[k++] = p[i + 1] + t * (p[j + 1] - p[i + 1]); }
            }
            p = Arrays.copyOf(r, k);
        }
        IntList l = new IntList();
        for (int i = 0; i < p.length; i += 2) add(l, p[i], p[i + 1]);
        if (l.size() < 6) return null;
        int[] ring = l.toArray();
        double area = 0;
        for (int i = 0; i < ring.length; i += 2) { int j = (i + 2) % ring.length; area += (double) ring[i] * ring[j + 1] - (double) ring[j] * ring[i + 1]; }
        if (area == 0) return null;
        if (area < 0) for (int i = 0, j = ring.length - 2; i < j; i += 2, j -= 2) {   // the format wants outer rings with a positive area
            int x = ring[i], y = ring[i + 1];
            ring[i] = ring[j]; ring[i + 1] = ring[j + 1]; ring[j] = x; ring[j + 1] = y;
        }
        return ring;
    }

    private static double inside(double x, double y, int side, double lo, double hi) {
        return switch (side) { case 0 -> x - lo; case 1 -> hi - x; case 2 -> y - lo; default -> hi - y; };
    }
}
