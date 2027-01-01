package com.jkbootup.maps.app.navigation;

import com.jkbootup.maps.app.MapsProperties;
import com.jkbootup.maps.app.shared.ApiException;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.match.HmmMatcher;
import com.jkbootup.maps.core.tile.TileBuilder;
import com.jkbootup.maps.core.tile.TileCache;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** What a map page needs besides routes: tiles, names, and the state of the traffic. */
@RestController
@ConditionalOnProperty(name = "maps.role", havingValue = "navigation", matchIfMissing = true)
class MapController {
    private static final MediaType MVT = MediaType.parseMediaType("application/vnd.mapbox-vector-tile");
    /** Up to this zoom the tiles are made at start: there are few of them, everybody looks at them, and they are the dear ones. */
    static final int MADE_AT_START = 13;

    record MapInfo(String name, String edition, double[] centre, double[] bounds, int minZoom, int maxZoom, int junctions, int roads, List<Named> bridges, List<Named> landmarks) {}
    record Named(String name, String kind, double lat, double lon) {}
    record TrafficInfo(double ageSeconds, int roadsMeasured, long weights, int closedRoads, boolean usualSpeedsLearned, List<BridgeSpeed> bridges) {}
    record BridgeSpeed(String name, int eastKmh, int westKmh, int freeKmh, boolean closed) {}
    record Trace(@NotEmpty @Size(max = 500) List<@Valid @NotNull TracePoint> points) {}
    record TracePoint(@DecimalMin("-90") @DecimalMax("90") double lat, @DecimalMin("-180") @DecimalMax("180") double lon, @PositiveOrZero long atMillis) {}
    record MatchedPoint(double lat, double lon, String road) {}

    private final MapWorld world;
    private final RoadsNow roads;
    private final Clock clock;
    private final TileBuilder builder;
    private final TileCache cache;
    /** Traffic tiles belong to one set of weights and are thrown away with it. */
    private record TrafficTiles(long weights, TileCache tiles) {}
    private final AtomicReference<TrafficTiles> trafficTiles = new AtomicReference<>(new TrafficTiles(0, null));
    private final TreeMap<String, List<Named>> names = new TreeMap<>();

    MapController(MapsProperties properties, MapWorld world, RoadsNow roads, Clock clock, MeterRegistry meters) {
        this.world = world;
        this.roads = roads;
        this.clock = clock;
        this.builder = new TileBuilder(world.city());
        this.cache = new TileCache(properties.tileCache().toBytes());
        for (int z = TileBuilder.MIN_ZOOM; z <= MADE_AT_START; z++) {
            int[] r = builder.range(z);
            for (int x = r[0]; x <= r[1]; x++) for (int y = r[2]; y <= r[3]; y++) base(z, x, y);
        }
        Gauge.builder("maps.tiles.cached.bytes", cache, TileCache::bytes).register(meters);
        Gauge.builder("maps.tiles.built", cache, c -> c.builds.sum()).register(meters);
        Gauge.builder("maps.tiles.hits", cache, c -> c.hits.sum()).register(meters);
        index();
    }

    private byte[] base(int z, int x, int y) { return cache.get(TileCache.key(z, x, y), () -> builder.base(z, x, y)); }

    /** The edition is part of the address, so a tile never changes and may be kept for ever by browsers and by the delivery network in front. */
    @GetMapping("/tiles/{edition}/{z}/{x}/{y}.mvt")
    ResponseEntity<byte[]> tile(@PathVariable String edition, @PathVariable int z, @PathVariable int x, @PathVariable int y) {
        if (!edition.equals(world.city().edition())) throw new ApiException(HttpStatus.NOT_FOUND, "other-edition", "This node serves the map " + world.city().edition() + ".");
        if (!builder.covers(z, x, y)) return ResponseEntity.noContent().cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic()).build();
        return ResponseEntity.ok().contentType(MVT).cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable()).body(base(z, x, y));
    }

    /** Traffic is a layer of its own: a few kilobytes that live for some seconds, over a base map that lives for months. */
    @GetMapping("/traffic/{z}/{x}/{y}.mvt")
    ResponseEntity<byte[]> traffic(@PathVariable int z, @PathVariable int x, @PathVariable int y) {
        if (!builder.covers(z, x, y)) return ResponseEntity.noContent().build();
        RoadsNow.Snapshot s = roads.now();
        TrafficTiles t = trafficTiles.updateAndGet(old -> old.weights >= s.number() ? old : new TrafficTiles(s.number(), new TileCache(4 << 20)));
        byte[] b = t.tiles.get(TileCache.key(z, x, y), () -> builder.traffic(z, x, y, s.live(), clock.millis()));
        return ResponseEntity.ok().contentType(MVT).cacheControl(CacheControl.maxAge(Duration.ofSeconds(5)).cachePublic()).body(b);
    }

    @GetMapping("/api/v1/map")
    MapInfo map() {
        City c = world.city();
        RoadGraph g = c.graph();
        double x0 = 1e9, y0 = 1e9, x1 = -1e9, y1 = -1e9;
        for (int v = 0; v < g.nodes; v++) { x0 = Math.min(x0, g.x[v]); x1 = Math.max(x1, g.x[v]); y0 = Math.min(y0, g.y[v]); y1 = Math.max(y1, g.y[v]); }
        return new MapInfo(c.name(), c.edition(), new double[] {g.projection.lat0(), g.projection.lon0()}, new double[] {g.projection.lat(y0), g.projection.lon(x0), g.projection.lat(y1), g.projection.lon(x1)},
                TileBuilder.MIN_ZOOM, TileBuilder.MAX_ZOOM, g.nodes, g.edges, c.bridges().stream().map(b -> named(b.name(), "bridge", g.from[b.eastward()])).toList(),
                c.places().stream().filter(p -> !p.kind().equals("district")).map(p -> named(p.name(), p.kind(), p.node())).toList());
    }

    private Named named(String name, String kind, int v) { RoadGraph g = world.graph(); return new Named(name, kind, g.projection.lat(g.y[v]), g.projection.lon(g.x[v])); }

    @GetMapping("/api/v1/traffic")
    TrafficInfo trafficState() {
        RoadsNow.Snapshot s = roads.now();
        RoadGraph g = world.graph();
        List<BridgeSpeed> bridges = world.city().bridges().stream().map(b -> new BridgeSpeed(b.name(), s.live().kmh(b.eastward()), s.live().kmh(b.westward()), g.classOf(b.eastward()).freeKmh, s.closed().contains(b.eastward()))).toList();
        return new TrafficInfo(Math.round(roads.trafficAgeSeconds() * 10) / 10.0, s.live().roads, s.number(), s.closed().size(), s.usualIsLearned(), bridges);
    }

    // ---------- search by name ----------
    private void index() {
        City c = world.city();
        c.places().forEach(p -> put(named(p.name(), p.kind(), p.node())));
        RoadGraph g = c.graph();
        // A street is found at its middle: the median of its pieces.
        Map<Integer, List<Integer>> pieces = new HashMap<>();
        for (int e = 0; e < g.edges; e++) pieces.computeIfAbsent(g.name[e], k -> new ArrayList<>()).add(e);
        pieces.values().forEach(l -> put(named(g.nameOf(l.getFirst()), g.classOf(l.getFirst()).name().toLowerCase(), g.from[l.get(l.size() / 2)])));
    }

    private void put(Named n) {
        // Every word is an entry, so "station" finds "Central Station".
        for (String w : n.name.toLowerCase().split(" ")) names.computeIfAbsent(w, k -> new ArrayList<>()).add(n);
    }

    @GetMapping("/api/v1/places")
    List<Named> places(@RequestParam @NotBlank @Size(max = 60) String q) {
        String[] words = q.trim().toLowerCase().split("\\s+");
        LinkedHashSet<Named> found = new LinkedHashSet<>();
        for (List<Named> l : names.subMap(words[0], words[0] + '\uffff').values())
            for (Named n : l) if (Arrays.stream(words).allMatch(w -> (" " + n.name.toLowerCase()).contains(" " + w))) found.add(n);
        List<String> rank = List.of("station", "harbour", "airport", "university", "hospital", "hall", "stadium", "district", "motorway", "arterial", "collector", "local");
        return found.stream().sorted(Comparator.comparingInt((Named n) -> rank.indexOf(n.kind)).thenComparing(Named::name)).limit(8).toList();
    }

    @PostMapping("/api/v1/match")
    List<MatchedPoint> match(@Valid @RequestBody Trace trace) {
        RoadGraph g = world.graph();
        List<HmmMatcher.Matched> m = new HmmMatcher(g, world.grid()).match(trace.points.stream().map(p -> new HmmMatcher.Point(g.projection.x(p.lon), g.projection.y(p.lat), p.atMillis)).toList());
        List<MatchedPoint> r = new ArrayList<>();
        for (HmmMatcher.Matched x : m) {
            if (x == null) { r.add(null); continue; }
            double t = x.metresAlong() / g.metres[x.edge()];
            int a = g.from[x.edge()], b = g.to[x.edge()];
            r.add(new MatchedPoint(g.projection.lat(g.y[a] + t * (g.y[b] - g.y[a])), g.projection.lon(g.x[a] + t * (g.x[b] - g.x[a])), g.nameOf(x.edge())));
        }
        return r;
    }
}
