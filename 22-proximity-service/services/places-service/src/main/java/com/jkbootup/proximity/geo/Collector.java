package com.jkbootup.proximity.geo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/** Checks candidates against the circle and keeps the nearest {@code limit} in a heap: 50,000 matches with limit 20 cost no sort of 50,000. */
final class Collector {
    private static final Comparator<Answer.Hit> NEAREST =
        Comparator.comparingDouble(Answer.Hit::distance).thenComparingLong(h -> h.point().id());

    private final Query q;
    private final PriorityQueue<Answer.Hit> worstOnTop = new PriorityQueue<>(NEAREST.reversed());
    private int matched, cells, candidates;

    Collector(Query q) { this.q = q; }

    void openedCell() { cells++; }

    void offer(Point p) {
        candidates++;
        if (q.tag() != Query.ANY && q.tag() != p.tag()) return;
        double d = Sphere.distance(q.centre().lat(), q.centre().lng(), p.lat(), p.lng());
        if (d > q.radius()) return;
        matched++;
        if (worstOnTop.size() == q.limit()) {
            Answer.Hit worst = worstOnTop.peek();
            if (d > worst.distance() || d == worst.distance() && p.id() > worst.point().id()) return;
            worstOnTop.poll();
        }
        worstOnTop.add(new Answer.Hit(p, d));
    }

    /** The distance that a further point must beat, or the radius while there is still room. */
    double bound() { return worstOnTop.size() < q.limit() ? q.radius() : worstOnTop.peek().distance(); }

    Answer answer() {
        List<Answer.Hit> hits = new ArrayList<>(worstOnTop);
        hits.sort(NEAREST);
        return new Answer(List.copyOf(hits), matched, cells, candidates);
    }
}
