package com.jkbootup.ride.geo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * "Which drivers are within R metres of this point?" without scanning every driver. Drivers are filed under the geohash cell of their
 * last position; a query looks only in the cells that can contain a point within R (the cell of the query and enough rings of
 * neighbours to cover R), then measures exact distances. Cost depends on the number of drivers near the query, not on the fleet.
 * The storage (in memory for tests, Redis in the service) sits behind {@link Directory}.
 */
public final class GeoIndex {
    /** Precision 6: cells about 1.2 km x 0.6 km, a good fit for a 1-5 km pickup search. */
    public static final int PRECISION = 6;
    public static final int MAX_RINGS = 12;

    public record Loc(double lat, double lon, long updatedAtMs, String cell, boolean available) {}

    public record Hit(String id, double distanceM, Loc loc) {}

    public interface Directory {
        Optional<Loc> get(String id);

        void put(String id, Loc loc);

        void remove(String id);

        void addToCell(String cell, String id);

        void removeFromCell(String cell, String id);

        Map<String, Set<String>> members(Set<String> cells);
    }

    private final Directory dir;
    private final long maxAgeMs;

    public GeoIndex(Directory dir, long maxAgeMs) {
        this.dir = dir;
        this.maxAgeMs = maxAgeMs;
    }

    public void update(String id, double lat, double lon, boolean available, long nowMs) {
        String cell = Geohash.encode(lat, lon, PRECISION);
        Optional<Loc> prev = dir.get(id);
        if (prev.isPresent() && !prev.get().cell().equals(cell)) dir.removeFromCell(prev.get().cell(), id);
        dir.addToCell(cell, id);
        dir.put(id, new Loc(lat, lon, nowMs, cell, available));
    }

    public void remove(String id) {
        dir.get(id).ifPresent(l -> dir.removeFromCell(l.cell(), id));
        dir.remove(id);
    }

    public Optional<Loc> location(String id) { return dir.get(id); }

    /** The nearest available, recently seen drivers within the radius, closest first. */
    public List<Hit> nearby(double lat, double lon, double radiusM, int limit, long nowMs, Set<String> exclude) {
        String centre = Geohash.encode(lat, lon, PRECISION);
        double side = GeoMath.minCellSideM(Geohash.decode(centre));
        int rings = (int) Math.min(MAX_RINGS, Math.ceil(radiusM / side));
        Set<String> cells = Geohash.block(centre, rings);
        Map<String, Set<String>> byCell = dir.members(cells);
        List<Hit> hits = new ArrayList<>();
        Set<String> done = new HashSet<>();
        for (var cellEntry : byCell.entrySet()) for (String id : cellEntry.getValue()) {
            if (exclude.contains(id) || !done.add(id)) continue;
            Optional<Loc> l = dir.get(id);
            if (l.isEmpty()) { dir.removeFromCell(cellEntry.getKey(), id); continue; }      // the driver expired: clean the stale cell entry
            Loc loc = l.get();
            if (!loc.available() || nowMs - loc.updatedAtMs() > maxAgeMs) continue;
            double d = GeoMath.distanceM(lat, lon, loc.lat(), loc.lon());
            if (d <= radiusM) hits.add(new Hit(id, d, loc));
        }
        hits.sort(Comparator.comparingDouble(Hit::distanceM));
        return hits.size() > limit ? hits.subList(0, limit) : hits;
    }

    /** Drivers (any status but fresh) in the query's cell block: the supply figure for surge pricing. */
    public int countAvailable(double lat, double lon, double radiusM, long nowMs) {
        return nearby(lat, lon, radiusM, Integer.MAX_VALUE, nowMs, Set.of()).size();
    }
}
