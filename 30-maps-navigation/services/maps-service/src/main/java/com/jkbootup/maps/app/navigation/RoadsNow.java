package com.jkbootup.maps.app.navigation;

import com.jkbootup.maps.app.MapsProperties;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.app.shared.Store;
import com.jkbootup.maps.app.shared.Worker;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.route.CustomizableHierarchy;
import com.jkbootup.maps.core.traffic.*;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Holds the road weights that answers are made from, and replaces them as a whole when traffic, closures or the hour change. A request takes the
 * current {@link Snapshot} once and keeps it, so it never mixes the traffic of two moments, and nobody waits for a lock.
 */
@Component
@ConditionalOnProperty(name = "maps.role", havingValue = "navigation", matchIfMissing = true)
class RoadsNow extends Worker {
    /** Even without news the weights are renewed this often: the hour moves on, and old measurements lose their weight. */
    private static final long RENEW_MILLIS = 30_000;

    record Snapshot(long number, CustomizableHierarchy.Metric metric, LiveSpeeds live, SpeedProfile usual, boolean usualIsLearned, Set<Integer> closed, long madeAtMillis) {}

    private final MapsProperties properties;
    private final MapWorld world;
    private final Store store;
    private final Clock clock;
    private final Timer customize;
    private final Map<Integer, RegionSpeeds> regions = new ConcurrentHashMap<>();
    private volatile boolean news;
    private volatile Snapshot now;
    /** Weights for departures at other hours, made when somebody asks. Four of them take about as much memory as four copies of the arcs. */
    private final Map<Integer, CustomizableHierarchy.Metric> hours = new LinkedHashMap<>(8, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, CustomizableHierarchy.Metric> e) { return size() > 4; }
    };
    private Object hoursMadeFor;

    RoadsNow(MapsProperties properties, MapWorld world, Store store, Clock clock, MeterRegistry meters) {
        this.properties = properties;
        this.world = world;
        this.store = store;
        this.clock = clock;
        this.customize = meters.timer("maps.customize");
        Gauge.builder("maps.traffic.age.seconds", this, r -> r.trafficAgeSeconds() < 0 ? Double.NaN : r.trafficAgeSeconds()).register(meters);
        Gauge.builder("maps.traffic.roads", this, r -> r.now.live.roads).register(meters);
        Gauge.builder("maps.weights.number", this, r -> r.now.number).register(meters);
        this.now = make(1, guess(world.graph()), false, Set.of());
    }

    /** Until the learned speeds are read: a flat share of each road's free speed. Rough, and better than no answer. */
    private static SpeedProfile guess(RoadGraph g) {
        byte[] row = new byte[g.edges];
        for (int e = 0; e < row.length; e++) row[e] = (byte) (g.classOf(e).freeKmh * 0.8);
        byte[][] rows = new byte[SpeedProfile.SLOTS][];
        Arrays.fill(rows, row);
        return new SpeedProfile(rows);
    }

    Snapshot now() { return now; }

    /** Seconds since the newest traffic report, or -1 when there has been none. */
    double trafficAgeSeconds() { long t = now.live.newestMillis; return t == 0 ? -1 : (clock.millis() - t) / 1000.0; }

    /** Called by the traffic feed. An older report than the one we hold is dropped: after a take-over two reporters may overlap. */
    void report(RegionSpeeds s) {
        if (!s.edition().equals(world.city().edition())) return;
        regions.merge(s.region(), s, (a, b) -> b.atMillis() > a.atMillis() ? b : a);
        news = true;
    }

    @Override protected void work() throws Exception {
        long nextClosures = 0;
        Set<Integer> closed = now.closed;
        while (isRunning()) {
            long t = clock.millis();
            if (t >= nextClosures) {
                nextClosures = t + properties.closuresEvery().toMillis();
                SpeedProfile usual = now.usual;
                boolean learned = now.usualIsLearned, changed = false;
                try {
                    if (!learned) {
                        byte[][] rows = store.profile(world.city().edition(), world.graph().edges);
                        if (rows != null) { usual = new SpeedProfile(rows); learned = changed = true; log.info("usual speeds loaded"); }
                    }
                    Set<Integer> read = new HashSet<>();
                    for (Store.Closure c : store.activeClosures(world.city().edition())) read.addAll(c.roads());
                    if (!read.equals(closed)) { closed = read; changed = true; }
                } catch (org.springframework.dao.DataAccessException e) {
                    log.debug("closures not readable, keeping the {} known ones", closed.size());
                }
                if (changed) { renew(usual, learned, closed); continue; }
            }
            if (news || t - now.madeAtMillis > RENEW_MILLIS) { news = false; renew(now.usual, now.usualIsLearned, closed); }
            // Reports of the eight regions arrive together; this pause gathers them into one renewal.
            Thread.sleep(250);
        }
    }

    private void renew(SpeedProfile usual, boolean learned, Set<Integer> closed) { now = make(now.number + 1, usual, learned, Set.copyOf(closed)); }

    private Snapshot make(long number, SpeedProfile usual, boolean learned, Set<Integer> closed) {
        return customize.record(() -> {
            long t = clock.millis();
            LiveSpeeds live = new LiveSpeeds(world.graph(), world.regions(), regions.values());
            return new Snapshot(number, world.hierarchy().customize(WeightModel.weights(world.graph(), usual, live, closed, t)), live, usual, learned, closed, t);
        });
    }

    /** Weights for a departure later on: the usual speeds of that hour, and roads that are closed now are assumed to stay closed. */
    CustomizableHierarchy.Metric at(long departMillis, Snapshot s) {
        int slot = SpeedProfile.slot(departMillis);
        synchronized (hours) {
            Object madeFor = List.of(System.identityHashCode(s.usual), s.closed);
            if (!madeFor.equals(hoursMadeFor)) { hours.clear(); hoursMadeFor = madeFor; }
            return hours.computeIfAbsent(slot, k -> world.hierarchy().customize(WeightModel.weights(world.graph(), s.usual, null, s.closed, departMillis - Math.floorMod(departMillis, 3_600_000L) + 1_800_000)));
        }
    }
}
