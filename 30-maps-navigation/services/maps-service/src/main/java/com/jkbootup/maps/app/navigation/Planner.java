package com.jkbootup.maps.app.navigation;

import com.jkbootup.maps.app.shared.ApiException;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.core.city.Projection;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.match.SegmentGrid;
import com.jkbootup.maps.core.route.CustomizableHierarchy;
import com.jkbootup.maps.core.route.SearchResult;
import com.jkbootup.maps.core.traffic.EtaModel;
import com.jkbootup.maps.core.traffic.LiveSpeeds;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Answers "how do I get there, and when": puts both ends on a road, searches, prices the drive hour by hour, and words it. */
@Service
@ConditionalOnProperty(name = "maps.role", havingValue = "navigation", matchIfMissing = true)
class Planner {
    /** A departure further away than this is planned with the usual speeds of its hour. */
    private static final long SOON_MILLIS = 30 * 60_000;
    private static final double SNAP_METRES = 1_000;
    /** 80 % of simulated rush-hour trips arrived within these bounds; see the arrival-time decision record. */
    static final double EARLY = 0.92, LATE = 1.09;

    record LatLon(double lat, double lon) {}
    record Leg(int seconds, int earliestSeconds, int latestSeconds, int metres, Instant arrival, List<double[]> line, List<Directions.Step> steps, List<String> via, List<Integer> roads) {}
    record Traffic(String state, double ageSeconds, long weights) {}
    record Plan(LatLon from, LatLon to, Instant departure, List<Leg> routes, Traffic traffic, int junctionsLookedAt, double searchMicros) {}

    private final MapWorld world;
    private final RoadsNow roads;
    private final Clock clock;
    private final Timer timer;
    private final Counter shed;
    /** The scratch memory of searches. Its size is also the limit of searches at a time: more than the cores can do would only make all of them slow. */
    private final ArrayBlockingQueue<CustomizableHierarchy.Metric.Query> searches;

    Planner(MapWorld world, RoadsNow roads, Clock clock, MeterRegistry meters) {
        this.world = world;
        this.roads = roads;
        this.clock = clock;
        this.timer = Timer.builder("maps.route").description("snap, search, arrival time and directions").register(meters);
        this.shed = meters.counter("maps.routes.shed");
        int places = Math.max(2, Runtime.getRuntime().availableProcessors() * 2);
        this.searches = new ArrayBlockingQueue<>(places);
        for (int i = 0; i < places; i++) searches.add(roads.now().metric().query());
    }

    Plan plan(LatLon from, LatLon to, Instant departAt, int alternatives, boolean withRoads) {
        return timer.record(() -> make(from, to, departAt, alternatives, withRoads));
    }

    private Plan make(LatLon from, LatLon to, Instant departAt, int alternatives, boolean withRoads) {
        long now = clock.millis(), depart = departAt == null ? now : Math.max(now, departAt.toEpochMilli());
        RoadsNow.Snapshot s = roads.now();
        SegmentGrid.Spot a = snap(from, "from", s), b = snap(to, "to", s);
        boolean soon = depart - now < SOON_MILLIS;
        CustomizableHierarchy.Metric metric = soon ? s.metric() : roads.at(depart, s);
        LiveSpeeds live = soon ? s.live() : null;

        List<SearchResult> found;
        double micros = 0;
        SearchResult direct = direct(a, b, metric.weights);
        if (direct != null) found = List.of(direct);
        else {
            CustomizableHierarchy.Metric.Query memory = borrow();
            try {
                long t = System.nanoTime();
                found = metric.query(memory).search(start(a, metric.weights), end(b, metric.weights), false, alternatives);
                micros = (System.nanoTime() - t) / 1e3;
            } finally {
                searches.add(memory);
            }
        }
        if (!found.getFirst().found()) throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "no-way", "Closed roads leave no way between these points.");

        RoadGraph g = world.graph();
        EtaModel eta = new EtaModel(g, s.usual());
        List<Leg> legs = new ArrayList<>();
        for (SearchResult r : found) legs.add(leg(g, r == direct ? r.edges() : whole(r, a, b), a, b, r == direct, eta, live, depart, now, withRoads));
        double age = roads.trafficAgeSeconds();
        String state = !soon ? "usual-for-that-hour" : age < 0 ? "usual" : age < 60 ? "live" : age * 1000 < LiveSpeeds.USELESS_AFTER_MILLIS ? "fading" : "usual";
        return new Plan(place(a), place(b), Instant.ofEpochMilli(depart), legs, new Traffic(state, Math.round(age * 10) / 10.0, s.number()), found.getFirst().settled(), Math.round(micros * 10) / 10.0);
    }

    private CustomizableHierarchy.Metric.Query borrow() {
        try {
            CustomizableHierarchy.Metric.Query q = searches.poll(250, TimeUnit.MILLISECONDS);
            if (q != null) return q;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        shed.increment();
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "busy", "All searches are taken. Try again in a moment.");
    }

    private SegmentGrid.Spot snap(LatLon p, String which, RoadsNow.Snapshot now) {
        Projection q = world.graph().projection;
        SegmentGrid.Spot s = world.grid().nearest(q.x(p.lon), q.y(p.lat), SNAP_METRES, e -> !now.closed().contains(e));
        if (s == null) throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "no-road-near", "There is no open road within 1 km of '" + which + "'.");
        return s;
    }

    private LatLon place(SegmentGrid.Spot s) {
        double[] p = point(s.edge(), s.metresAlong());
        return new LatLon(p[0], p[1]);
    }

    private double[] point(int e, double along) {
        RoadGraph g = world.graph();
        double t = along / g.metres[e];
        return new double[] {round(g.projection.lat(g.y[g.from[e]] + t * (g.y[g.to[e]] - g.y[g.from[e]]))), round(g.projection.lon(g.x[g.from[e]] + t * (g.x[g.to[e]] - g.x[g.from[e]])))};
    }

    private static double round(double d) { return Math.round(d * 1e6) / 1e6; }

    /** From the middle of a two-way street one may leave towards either end. */
    private CustomizableHierarchy.Seeds start(SegmentGrid.Spot s, int[] w) {
        RoadGraph g = world.graph();
        int e = s.edge(), back = g.twin[e];
        double rest = 1 - s.metresAlong() / g.metres[e];
        int ahead = part(w[e], rest);
        return back < 0 ? new CustomizableHierarchy.Seeds(new int[] {g.to[e]}, new int[] {ahead}) : new CustomizableHierarchy.Seeds(new int[] {g.to[e], g.from[e]}, new int[] {ahead, part(w[back], 1 - rest)});
    }

    private CustomizableHierarchy.Seeds end(SegmentGrid.Spot s, int[] w) {
        RoadGraph g = world.graph();
        int e = s.edge(), back = g.twin[e];
        double done = s.metresAlong() / g.metres[e];
        int ahead = part(w[e], done);
        return back < 0 ? new CustomizableHierarchy.Seeds(new int[] {g.from[e]}, new int[] {ahead}) : new CustomizableHierarchy.Seeds(new int[] {g.from[e], g.to[e]}, new int[] {ahead, part(w[back], 1 - done)});
    }

    private static int part(int weight, double share) { return weight >= RoadGraph.CLOSED ? RoadGraph.CLOSED : (int) (weight * share); }

    /** Both ends on the same street with the destination ahead: no search needed. Null otherwise. */
    private SearchResult direct(SegmentGrid.Spot a, SegmentGrid.Spot b, int[] w) {
        RoadGraph g = world.graph();
        if (a.edge() == b.edge()) {
            boolean ahead = b.metresAlong() >= a.metresAlong();
            int e = ahead ? a.edge() : g.twin[a.edge()];
            if (e >= 0 && w[e] < RoadGraph.CLOSED) return new SearchResult(part(w[e], Math.abs(b.metresAlong() - a.metresAlong()) / g.metres[e]), new int[] {e}, 0, new int[0]);
        } else if (a.edge() == g.twin[b.edge()]) return direct(a, new SegmentGrid.Spot(a.edge(), g.metres[a.edge()] - b.metresAlong(), b.distance()), w);
        return null;
    }

    /** The search runs from junction to junction; here the pieces of road before and after are put on. */
    private int[] whole(SearchResult r, SegmentGrid.Spot a, SegmentGrid.Spot b) {
        RoadGraph g = world.graph();
        int n = r.edges().length;
        int first = n > 0 ? g.from[r.edges()[0]] : -1, last = n > 0 ? g.to[r.edges()[n - 1]] : -1;
        int before, after;
        if (n > 0) {
            before = first == g.to[a.edge()] ? a.edge() : g.twin[a.edge()];
            after = last == g.from[b.edge()] ? b.edge() : g.twin[b.edge()];
        } else {                          // both ends touch the same junction
            int meet = g.to[a.edge()] == g.from[b.edge()] || g.to[a.edge()] == g.to[b.edge()] ? g.to[a.edge()] : g.from[a.edge()];
            before = meet == g.to[a.edge()] ? a.edge() : g.twin[a.edge()];
            after = meet == g.from[b.edge()] ? b.edge() : g.twin[b.edge()];
        }
        int[] all = new int[n + 2];
        all[0] = before;
        System.arraycopy(r.edges(), 0, all, 1, n);
        all[n + 1] = after;
        return all;
    }

    private Leg leg(RoadGraph g, int[] e, SegmentGrid.Spot a, SegmentGrid.Spot b, boolean direct, EtaModel eta, LiveSpeeds live, long depart, long now, boolean withRoads) {
        int last = e.length - 1;
        double startAt = e[0] == a.edge() ? a.metresAlong() : g.metres[e[0]] - a.metresAlong();
        double endAt = direct ? (e[0] == b.edge() ? b.metresAlong() : e[0] == g.twin[b.edge()] ? g.metres[e[0]] - b.metresAlong() : startAt) : e[last] == b.edge() ? b.metresAlong() : g.metres[e[last]] - b.metresAlong();
        double first = 1 - startAt / g.metres[e[0]], end = endAt / g.metres[e[last]];
        double millis = eta.millis(e, first, end, live, depart, now), metres = direct ? Math.max(0, endAt - startAt) : first * g.metres[e[0]] + end * g.metres[e[last]];
        List<double[]> line = new ArrayList<>(e.length + 1);
        line.add(point(e[0], startAt));
        for (int i = 0; i < last; i++) { line.add(point(e[i], g.metres[e[i]])); if (i > 0) metres += g.metres[e[i]]; }
        line.add(point(e[last], endAt));
        List<Directions.Step> steps = Directions.of(g, e, direct ? Math.max(0, first + end - 1) : first, end, null);
        List<String> via = steps.stream().filter(s -> s.metres() > 0).sorted((x, y) -> y.metres() - x.metres()).map(Directions.Step::road).distinct().limit(2).toList();
        int seconds = (int) Math.max(1, Math.round(millis / 1000));
        return new Leg(seconds, (int) (seconds * EARLY), (int) Math.ceil(seconds * LATE), (int) Math.round(metres), Instant.ofEpochMilli(depart + (long) millis), line, steps, via,
                withRoads ? java.util.Arrays.stream(e).boxed().toList() : null);
    }
}
