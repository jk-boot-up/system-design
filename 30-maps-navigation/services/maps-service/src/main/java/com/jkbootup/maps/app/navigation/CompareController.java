package com.jkbootup.maps.app.navigation;

import com.jkbootup.maps.app.MapsProperties;
import com.jkbootup.maps.app.shared.ApiException;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.route.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;

/**
 * Runs one trip through all routing methods and tells which junctions each one looked at, for the map page to draw. All of them use free roads, because
 * the classic hierarchy is built for one set of weights only: which is the very reason why it does not answer real requests here.
 */
@RestController
@ConditionalOnProperty(name = "maps.role", havingValue = "navigation", matchIfMissing = true)
class CompareController extends com.jkbootup.maps.app.shared.Worker {
    record Method(String name, int seconds, int junctionsLookedAt, double micros, List<double[]> looked) {}
    record Comparison(List<double[]> line, List<Method> methods) {}

    private static final int RUNS = 6;
    private static final int MOST_POINTS = 4_000;
    private final MapsProperties properties;
    private final MapWorld world;
    private final int[] weights;
    private final CustomizableHierarchy.Metric metric;
    private volatile ContractionHierarchy classic;
    /** Each comparison may touch the whole city five times, so at most two run at once. */
    private final Semaphore places = new Semaphore(2);

    CompareController(MapsProperties properties, MapWorld world) {
        this.properties = properties;
        this.world = world;
        this.weights = world.graph().freeFlowWeights();
        this.metric = world.hierarchy().customize(weights);
    }

    @Override protected void work() throws Exception {
        if (properties.classicHierarchy() && classic == null) {
            long t = System.nanoTime();
            classic = ContractionHierarchy.build(world.graph(), weights);
            log.info("classic hierarchy built in {} ms", (System.nanoTime() - t) / 1_000_000);
        }
        while (isRunning()) Thread.sleep(400);
    }

    @GetMapping("/api/v1/routes/compare")
    Comparison compare(@RequestParam String from, @RequestParam String to) {
        RoadGraph g = world.graph();
        int s = junction(from, "from"), t = junction(to, "to");
        if (!places.tryAcquire()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "busy", "Two comparisons are already running.");
        try {
            List<Router> routers = new ArrayList<>(List.of(Dijkstra.plain(g, weights), new BidirectionalDijkstra(g, weights), Dijkstra.aStar(g, weights), metric.query()));
            if (classic != null) routers.add(classic.router());
            List<Method> methods = new ArrayList<>();
            List<double[]> line = new ArrayList<>();
            for (Router r : routers) {
                // The fastest of several runs: a single one measures how warm the memory and the compiler are, not the method.
                SearchResult x = null;
                double micros = Double.MAX_VALUE;
                for (int i = 0; i < RUNS; i++) {
                    long began = System.nanoTime();
                    x = r.route(s, t, false);
                    micros = Math.min(micros, (System.nanoTime() - began) / 1e3);
                }
                int[] looked = r.route(s, t, true).touched();
                int step = Math.max(1, (looked.length + MOST_POINTS - 1) / MOST_POINTS);
                List<double[]> points = new ArrayList<>();
                for (int i = 0; i < looked.length; i += step) points.add(at(g, looked[i]));
                methods.add(new Method(r.name(), Math.round(x.millis() / 1000f), x.settled(), Math.round(micros * 10) / 10.0, points));
                if (line.isEmpty()) { line.add(at(g, s)); for (int e : x.edges()) line.add(at(g, g.to[e])); }
            }
            return new Comparison(line, methods);
        } finally {
            places.release();
        }
    }

    private int junction(String point, String name) {
        Planner.LatLon p = RouteController.point(point, name);
        return world.graph().nearestNode(world.graph().projection.x(p.lon()), world.graph().projection.y(p.lat()));
    }

    private static double[] at(RoadGraph g, int v) { return new double[] {Math.round(g.projection.lat(g.y[v]) * 1e5) / 1e5, Math.round(g.projection.lon(g.x[v]) * 1e5) / 1e5}; }
}
