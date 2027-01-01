package com.jkbootup.proximity.geo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * A tree over the map: a node that holds more than {@code capacity} points splits into four. A dense city gets small cells and a desert keeps
 * one large one, without anybody choosing a cell size. The price is a structure of objects that lives in memory only and changes shape under
 * writes.
 */
public final class QuadtreeIndex extends LockedIndex {
    /** Below about a metre a split separates nothing real; without a limit, two shops at one position would split for ever. */
    static final int MAX_DEPTH = 25;

    private static final class Node {
        final GeoBox box;
        final int depth;
        List<Point> points = new ArrayList<>();                           // null in an inner node
        Node[] children;                                                  // null in a leaf
        int count;                                                        // points in the whole subtree

        Node(GeoBox box, int depth) { this.box = box; this.depth = depth; }

        /** Half-open on the south and west side, so that every point belongs to exactly one child. */
        Node childFor(Point p) {
            double midLat = (box.south() + box.north()) / 2, midLng = (box.west() + box.east()) / 2;
            return children[(p.lat() >= midLat ? 2 : 0) + (p.lng() >= midLng ? 1 : 0)];
        }
    }

    private final int capacity;
    private final Node root = new Node(GeoBox.WORLD, 0);

    public QuadtreeIndex() { this(64); }

    public QuadtreeIndex(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity must be at least 1");
        this.capacity = capacity;
    }

    @Override public String name() { return "quadtree"; }

    @Override
    void insert(Point p) {
        Node n = root;
        for (n.count++; n.children != null; n.count++) n = n.childFor(p);
        n.points.add(p);
        while (n.count > capacity && n.depth < MAX_DEPTH) {
            split(n);
            Node full = null;
            for (Node c : n.children) if (c.count > capacity) full = c;   // all points can fall into the same quarter
            if (full == null) return;
            n = full;
        }
    }

    private static void split(Node n) {
        GeoBox b = n.box;
        double midLat = (b.south() + b.north()) / 2, midLng = (b.west() + b.east()) / 2;
        n.children = new Node[] {
            new Node(new GeoBox(b.south(), b.west(), midLat, midLng), n.depth + 1), new Node(new GeoBox(b.south(), midLng, midLat, b.east()), n.depth + 1),
            new Node(new GeoBox(midLat, b.west(), b.north(), midLng), n.depth + 1), new Node(new GeoBox(midLat, midLng, b.north(), b.east()), n.depth + 1)};
        for (Point p : n.points) {
            Node c = n.childFor(p);
            c.points.add(p);
            c.count++;
        }
        n.points = null;
    }

    @Override
    void delete(Point p) {
        Node mergeable = null;
        Node n = root;
        for (n.count--; n.children != null; n.count--) {
            // Merge at half the capacity, not at the capacity: a point that comes and goes at the limit must not split and merge each time.
            if (mergeable == null && n.count <= capacity / 2) mergeable = n;
            n = n.childFor(p);
        }
        for (int i = 0; i < n.points.size(); i++)
            if (n.points.get(i).id() == p.id()) { n.points.remove(i); break; }
        if (mergeable != null) {
            List<Point> all = new ArrayList<>();
            gather(mergeable, all);
            mergeable.children = null;
            mergeable.points = all;
        }
    }

    private static void gather(Node n, List<Point> into) {
        if (n.children == null) into.addAll(n.points); else for (Node c : n.children) gather(c, into);
    }

    @Override void collect(Query q, Collector to) { collect(root, q, to); }

    private static void collect(Node n, Query q, Collector to) {
        if (n.count == 0 || n.box.distanceTo(q.centre().lat(), q.centre().lng()) > q.radius()) return;
        to.openedCell();
        if (n.children == null) n.points.forEach(to::offer); else for (Node c : n.children) collect(c, q, to);
    }

    /**
     * The tree can do better than growing circles: always open the node nearest to the centre, and stop when it is further away than the k-th
     * best point so far. Nothing beyond it can be nearer.
     */
    @Override
    public Answer nearest(Query q) {
        record Open(Node node, double distance) {}
        return reading(q, to -> {
            PriorityQueue<Open> open = new PriorityQueue<>(Comparator.comparingDouble(Open::distance));
            open.add(new Open(root, 0));
            while (!open.isEmpty() && open.peek().distance() <= to.bound()) {
                Node n = open.poll().node();
                to.openedCell();
                if (n.children == null) { n.points.forEach(to::offer); continue; }
                for (Node c : n.children) {
                    if (c.count == 0) continue;
                    double d = c.box.distanceTo(q.centre().lat(), q.centre().lng());
                    if (d <= to.bound()) open.add(new Open(c, d));
                }
            }
        });
    }

    @Override
    public List<List<LatLng>> cells(Query q) {
        List<List<LatLng>> out = new ArrayList<>();
        reading(q, to -> leaves(root, q, out));
        return out;
    }

    private static void leaves(Node n, Query q, List<List<LatLng>> out) {
        if (n.box.distanceTo(q.centre().lat(), q.centre().lng()) > q.radius()) return;
        if (n.children == null) out.add(Rings.of(n.box)); else for (Node c : n.children) leaves(c, q, out);
    }

    /** For the tests: checks counts, borders and sizes of the whole tree, and returns its depth. */
    int checkInvariants() { return check(root); }

    private int check(Node n) {
        if (n.children == null) {
            if (n.count != n.points.size()) throw new IllegalStateException("a leaf counts " + n.count + " but holds " + n.points.size());
            if (n.count > capacity && n.depth < MAX_DEPTH) throw new IllegalStateException("a leaf is over capacity");
            for (Point p : n.points) if (!n.box.contains(p.lat(), p.lng())) throw new IllegalStateException("a point lies outside its leaf");
            return n.depth;
        }
        int sum = 0, depth = 0;
        for (Node c : n.children) { sum += c.count; depth = Math.max(depth, check(c)); }
        if (sum != n.count) throw new IllegalStateException("an inner node counts " + n.count + " but its children hold " + sum);
        return depth;
    }
}
