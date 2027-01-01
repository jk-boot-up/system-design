package com.jkbootup.maps.core.match;

import com.jkbootup.maps.core.city.RoadGraph;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns the positions of one vehicle into observations of roads. It matches a short sliding window and reports only the part that has a few
 * later points behind it, because the newest points often change their road when the next one arrives.
 */
public final class VehicleTracker {
    static final int WINDOW = 9;
    /** The newest points, which are not reported yet. */
    static final int UNSETTLED = 2;
    private static final int CONTEXT = 2;
    private static final long GAP_MILLIS = 30_000;

    private final RoadGraph g;
    private final long vehicle;
    private final List<HmmMatcher.Point> window = new ArrayList<>();
    private long reportedUntil = Long.MIN_VALUE;
    private long newest = Long.MIN_VALUE;

    public VehicleTracker(RoadGraph g, long vehicle) {
        this.g = g;
        this.vehicle = vehicle;
    }

    public long newestMillis() { return newest; }

    /** @return new observations, mostly none; every few points a handful */
    public List<Observation> add(HmmMatcher.Point p, HmmMatcher matcher) {
        if (p.atMillis() <= newest) return List.of();              // repeated or overtaken: already told
        if (!window.isEmpty()) {
            HmmMatcher.Point last = window.getLast();
            double seconds = (p.atMillis() - last.atMillis()) / 1000.0;
            if (seconds * 1000 > GAP_MILLIS) { window.clear(); reportedUntil = Long.MIN_VALUE; }
            else if (Math.hypot(p.x() - last.x(), p.y() - last.y()) > HmmMatcher.FASTEST_METRES_PER_SECOND * seconds + 5 * HmmMatcher.SIGMA) return List.of();   // no car is that fast
        }
        newest = p.atMillis();
        window.add(p);
        if (window.size() < WINDOW) return List.of();

        List<HmmMatcher.Matched> matched = matcher.match(window);
        int end = window.size() - 1 - UNSETTLED;
        List<Observation> result = observations(matched, end);
        reportedUntil = window.get(end).atMillis();
        window.subList(0, end - CONTEXT).clear();
        return result;
    }

    private static final class Sum { double metres, millis; long from; }

    private List<Observation> observations(List<HmmMatcher.Matched> matched, int end) {
        Map<Integer, Sum> sums = new LinkedHashMap<>();
        for (int i = 0; i < end; i++) {
            HmmMatcher.Matched a = matched.get(i), b = matched.get(i + 1);
            long t = window.get(i).atMillis(), dt = window.get(i + 1).atMillis() - t;
            if (t < reportedUntil || a == null || b == null || b.starts()) continue;
            if (a.edge() == b.edge() && b.fromPrevious().length == 0 && b.metresAlong() >= a.metresAlong() - 3 * HmmMatcher.SIGMA) {
                // Signed on purpose: the forward and backward noise of a standing car must cancel, not add up to a slow drive.
                add(sums, a.edge(), b.metresAlong() - a.metresAlong(), dt, t);
                continue;
            }
            double first = g.metres[a.edge()] - a.metresAlong(), total = first + b.metresAlong();
            for (int e : b.fromPrevious()) total += g.metres[e];
            if (total <= 0) continue;
            double at = t;
            at = part(sums, a.edge(), first, dt / total, at);
            for (int e : b.fromPrevious()) at = part(sums, e, g.metres[e], dt / total, at);
            part(sums, b.edge(), b.metresAlong(), dt / total, at);
        }
        List<Observation> r = new ArrayList<>(sums.size());
        sums.forEach((edge, s) -> { if (s.millis >= 1) r.add(new Observation(vehicle, edge, s.from, Math.max(0, s.metres), (int) Math.round(s.millis))); });
        return r;
    }

    private static double part(Map<Integer, Sum> sums, int edge, double metres, double millisPerMetre, double at) {
        add(sums, edge, metres, metres * millisPerMetre, (long) at);
        return at + metres * millisPerMetre;
    }

    private static void add(Map<Integer, Sum> sums, int edge, double metres, double millis, long from) {
        Sum s = sums.computeIfAbsent(edge, k -> { Sum n = new Sum(); n.from = from; return n; });
        s.metres += metres;
        s.millis += millis;
    }
}
