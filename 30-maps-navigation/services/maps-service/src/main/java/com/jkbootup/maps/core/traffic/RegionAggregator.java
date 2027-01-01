package com.jkbootup.maps.core.traffic;

import com.jkbootup.maps.core.match.Observation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The present speed of the roads of one region, from the observations of the last minutes. Observations are kept in half-minute buckets by the time
 * at which they happened. The result depends only on which observations arrived, not on their order or how often: replaying the last
 * window of the log after a crash gives the same numbers. Not safe for several threads; one consumer owns a region.
 */
public final class RegionAggregator {
    public static final long BUCKET_MILLIS = 30_000;
    public static final int BUCKETS = 10;
    /** What must be read again after a restart. */
    public static final long WINDOW_MILLIS = BUCKET_MILLIS * BUCKETS;
    /** An observation loses half its weight in this time, so a new jam outvotes the free road of three minutes ago. */
    private static final double HALF_LIFE_MILLIS = 75_000;
    /** One vehicle is not traffic: it may be parking. It would also show where one person is. */
    public static final int MIN_VEHICLES = 2;

    private static final class Bucket {
        double metres, millis;
        final Set<Long> seen = new HashSet<>();
        final Set<Long> vehicles = new HashSet<>();
    }

    private final int region;
    private final String edition;
    private final Map<Integer, Map<Long, Bucket>> roads = new HashMap<>();
    private long newest;

    public RegionAggregator(int region, String edition) {
        this.region = region;
        this.edition = edition;
    }

    /** @return false when it was already counted or is too old to matter */
    public boolean add(Observation o) {
        newest = Math.max(newest, o.fromMillis());
        long bucket = Math.floorDiv(o.fromMillis(), BUCKET_MILLIS);
        if (bucket <= Math.floorDiv(newest, BUCKET_MILLIS) - BUCKETS) return false;
        Bucket b = roads.computeIfAbsent(o.edge(), k -> new HashMap<>()).computeIfAbsent(bucket, k -> new Bucket());
        if (!b.seen.add(o.vehicle() * 0x9E3779B97F4A7C15L ^ o.fromMillis())) return false;
        b.vehicles.add(o.vehicle());
        b.metres += o.metres();
        b.millis += o.millis();
        return true;
    }

    public int roadsHeld() { return roads.size(); }

    /** The state at a moment; buckets that have left the window are forgotten on the way. */
    public RegionSpeeds speeds(long nowMillis) {
        long oldest = Math.floorDiv(nowMillis, BUCKET_MILLIS) - BUCKETS;
        List<int[]> rows = new ArrayList<>();
        roads.values().removeIf(buckets -> { buckets.keySet().removeIf(b -> b <= oldest); return buckets.isEmpty(); });
        roads.forEach((edge, buckets) -> {
            double metres = 0, millis = 0;
            Set<Long> vehicles = new HashSet<>();
            for (Map.Entry<Long, Bucket> e : buckets.entrySet()) {
                double age = Math.max(0, nowMillis - (e.getKey() * BUCKET_MILLIS + BUCKET_MILLIS / 2.0)), weight = Math.pow(0.5, age / HALF_LIFE_MILLIS);
                metres += weight * e.getValue().metres;
                millis += weight * e.getValue().millis;
                vehicles.addAll(e.getValue().vehicles);
            }
            // Metres over time, not the mean of speeds: a car that needs a minute for the road must count for a minute.
            if (vehicles.size() >= MIN_VEHICLES && millis > 0)
                rows.add(new int[] {edge, (int) Math.max(1, Math.min(127, Math.round(metres * 3600 / millis))), Math.min(127, vehicles.size())});
        });
        rows.sort((a, b) -> Integer.compare(a[0], b[0]));
        int[] edges = new int[rows.size()];
        byte[] kmh = new byte[edges.length], count = new byte[edges.length];
        for (int i = 0; i < edges.length; i++) { edges[i] = rows.get(i)[0]; kmh[i] = (byte) rows.get(i)[1]; count[i] = (byte) rows.get(i)[2]; }
        return new RegionSpeeds(region, edition, nowMillis, edges, kmh, count);
    }
}
