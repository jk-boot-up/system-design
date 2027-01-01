package com.jkbootup.maps.app.fleet;

import com.jkbootup.maps.app.MapsProperties;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.app.shared.Worker;
import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.match.HmmMatcher;
import com.jkbootup.maps.core.route.Dijkstra;
import com.jkbootup.maps.core.sim.Drive;
import com.jkbootup.maps.core.sim.TrueTraffic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pretends to be the city's drivers. They ask the navigation for a route like any phone, drive it at the true speeds, and send positions with the
 * error of a phone. Some go back and forth over the main bridge whatever happens, as buses do; they are the witnesses of a jam there.
 */
@Component
@ConditionalOnProperty(name = "maps.role", havingValue = "fleet")
class FleetRunner extends Worker {
    private static final class Vehicle {
        String id;
        Drive drive;
        int[] corridor;
        long restUntil, departed;
        int predicted, metres;
        UUID trip;
    }

    private final MapsProperties.Fleet settings;
    private final MapWorld world;
    private final Clock clock;
    private final RestClient navigation, traffic;
    private final Random random;
    final TrueTraffic truth;
    final City.Bridge mainBridge;
    final AtomicLong sent = new AtomicLong(), refused = new AtomicLong(), arrivals = new AtomicLong(), routeFailures = new AtomicLong();
    final int vehicles;

    FleetRunner(MapsProperties properties, MapWorld world, Clock clock) {
        this.settings = properties.fleet();
        this.vehicles = settings.vehicles();
        this.world = world;
        this.clock = clock;
        this.random = new Random(properties.citySeed());
        this.truth = new TrueTraffic(world.city(), properties.citySeed() + 1);
        SimpleClientHttpRequestFactory http = new SimpleClientHttpRequestFactory();
        http.setConnectTimeout(Duration.ofSeconds(2));
        http.setReadTimeout(Duration.ofSeconds(5));
        navigation = RestClient.builder().requestFactory(http).baseUrl(settings.navigationUrl()).build();
        traffic = RestClient.builder().requestFactory(http).baseUrl(settings.trafficUrl()).build();
        RoadGraph g = world.graph();
        mainBridge = world.city().bridges().stream().min(Comparator.comparingDouble(b -> Math.abs(g.y[g.from[b.eastward()]]))).orElseThrow();
    }

    @Override protected void work() throws Exception {
        int[][] corridor = corridor();
        List<Vehicle> all = new ArrayList<>();
        for (int i = 0; i < settings.vehicles(); i++) {
            Vehicle v = new Vehicle();
            v.id = "vehicle-%05d-%s".formatted(i, Long.toHexString(random.nextLong()));
            if (i < settings.vehicles() * settings.corridorShare()) v.corridor = corridor[i % 2];
            // Not all at once: phones do not start their trips in the same second either.
            v.restUntil = clock.millis() + random.nextInt(v.corridor == null ? 20_000 : 60_000);
            all.add(v);
        }
        long tick = settings.reportEvery().toMillis();
        for (long next = clock.millis(); isRunning(); next += tick) {
            List<Map<String, Object>> reports = new ArrayList<>();
            for (Vehicle v : all) move(v, tick, reports);
            for (int i = 0; i < reports.size(); i += 400) send(reports.subList(i, Math.min(reports.size(), i + 400)));
            long wait = next + tick - clock.millis();
            if (wait > 0) Thread.sleep(wait); else next = clock.millis() - tick;       // too slow for real time: skip instead of racing
        }
    }

    private void move(Vehicle v, long tick, List<Map<String, Object>> reports) {
        long now = clock.millis();
        if (v.drive == null) {
            if (now < v.restUntil) return;
            depart(v, now);
            if (v.drive == null) return;
        }
        if (v.drive.advance(now - v.drive.now())) {
            HmmMatcher.Point p = v.drive.position();
            var q = world.graph().projection;
            reports.add(Map.of("vehicleId", v.id, "positions", List.of(Map.of("lat", q.lat(p.y()), "lon", q.lon(p.x()), "atMillis", p.atMillis()))));
            return;
        }
        arrivals.incrementAndGet();
        int actual = (int) Math.max(1, (v.drive.now() - v.departed) / 1000);
        if (v.trip != null) try {
            traffic.put().uri("/api/v1/trips/{id}/arrival", v.trip).body(Map.of("metres", v.metres, "predictedSeconds", v.predicted, "actualSeconds", actual)).retrieve().toBodilessEntity();
        } catch (RestClientException e) { log.debug("arrival not stored: {}", e.getMessage()); }
        v.drive = null;
        v.restUntil = now + random.nextInt(8_000);
        if (v.corridor != null) v.id = "vehicle-" + Long.toHexString(random.nextLong());     // the next one over the bridge is somebody else
    }

    private void depart(Vehicle v, long now) {
        if (v.corridor != null) { v.drive = new Drive(world.graph(), truth, v.corridor, now, settings.noiseMetres(), random); return; }
        RoadGraph g = world.graph();
        try {
            JsonNode plan = navigation.get().uri("/api/v1/routes?from={a}&to={b}&roads=true", somewhere(g), somewhere(g)).retrieve().body(JsonNode.class);
            JsonNode leg = plan.get("routes").get(0);
            int[] roads = new int[leg.get("roads").size()];
            for (int i = 0; i < roads.length; i++) roads[i] = leg.get("roads").get(i).asInt();
            // The prediction is for the trip from door to door; the simulated car drives whole roads. On a trip of minutes the difference is seconds.
            v.drive = new Drive(g, truth, roads, now, settings.noiseMetres(), random);
            v.departed = now;
            v.predicted = leg.get("seconds").asInt();
            v.metres = Math.max(1, leg.get("metres").asInt());
            v.trip = v.predicted >= 120 ? UUID.randomUUID() : null;
        } catch (RestClientException e) {
            routeFailures.incrementAndGet();
            v.restUntil = now + 3_000 + random.nextInt(5_000);
        }
    }

    private String somewhere(RoadGraph g) {
        int v = random.nextInt(g.nodes);
        // Most trips are short: the second end is drawn near the first by keeping to the inner city half of the time.
        for (int i = 0; i < 20 && random.nextBoolean() && Math.hypot(g.x[v], g.y[v]) > 4_000; i++) v = random.nextInt(g.nodes);
        return "%.6f,%.6f".formatted(g.projection.lat(g.y[v]), g.projection.lon(g.x[v]));
    }

    private void send(List<Map<String, Object>> reports) {
        try {
            traffic.post().uri("/api/v1/positions").body(Map.of("reports", reports)).retrieve().toBodilessEntity();
            sent.addAndGet(reports.size());
        } catch (RestClientException e) {
            refused.addAndGet(reports.size());
        }
    }

    /** About 700 metres of approach on both sides of the main bridge, one path for each direction. */
    private int[][] corridor() {
        RoadGraph g = world.graph();
        int west = g.from[mainBridge.eastward()], east = g.to[mainBridge.eastward()];
        int a = g.nearestNode(g.x[west] - 700, g.y[west] + 150), b = g.nearestNode(g.x[east] + 700, g.y[east] - 150);
        Dijkstra d = Dijkstra.plain(g, g.freeFlowWeights());
        return new int[][] {join(d.route(a, west, false).edges(), mainBridge.eastward(), d.route(east, b, false).edges()),
                join(d.route(b, east, false).edges(), mainBridge.westward(), d.route(west, a, false).edges())};
    }

    private static int[] join(int[] a, int middle, int[] b) {
        int[] r = Arrays.copyOf(a, a.length + 1 + b.length);
        r[a.length] = middle;
        System.arraycopy(b, 0, r, a.length + 1, b.length);
        return r;
    }
}
