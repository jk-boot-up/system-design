package com.jkbootup.ride.geo;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.ride.core.Pricing;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GeoTest {
    /** In-memory directory for tests. */
    static final class MemDirectory implements GeoIndex.Directory {
        final Map<String, GeoIndex.Loc> locs = new HashMap<>();
        final Map<String, Set<String>> cells = new HashMap<>();
        public Optional<GeoIndex.Loc> get(String id) { return Optional.ofNullable(locs.get(id)); }
        public void put(String id, GeoIndex.Loc l) { locs.put(id, l); }
        public void remove(String id) { locs.remove(id); }
        public void addToCell(String c, String id) { cells.computeIfAbsent(c, k -> new HashSet<>()).add(id); }
        public void removeFromCell(String c, String id) { Set<String> s = cells.get(c); if (s != null) s.remove(id); }
        public Map<String, Set<String>> members(Set<String> wanted) {
            Map<String, Set<String>> out = new HashMap<>();
            for (String c : wanted) if (cells.containsKey(c)) out.put(c, new HashSet<>(cells.get(c)));
            return out;
        }
    }

    // ---- geohash
    @Test
    void matchesKnownGeohashes() {
        assertThat(Geohash.encode(57.64911, 10.40744, 11)).isEqualTo("u4pruydqqvj");        // the reference example from the geohash literature
        assertThat(Geohash.encode(42.6, -5.6, 5)).isEqualTo("ezs42");
        assertThat(Geohash.encode(0, 0, 3)).isEqualTo("s00");
    }

    @Test
    void decodeContainsTheEncodedPointAndRoundTrips() {
        Random r = new Random(1);
        for (int i = 0; i < 2000; i++) {
            double lat = r.nextDouble() * 180 - 90, lon = r.nextDouble() * 360 - 180;
            int p = 1 + r.nextInt(10);
            var b = Geohash.decode(Geohash.encode(lat, lon, p));
            assertThat(lat).isBetween(b.latMin(), b.latMax());
            assertThat(lon).isBetween(b.lonMin(), b.lonMax());
            assertThat(Geohash.encode(b.centerLat(), b.centerLon(), p)).isEqualTo(Geohash.encode(lat, lon, p));
        }
    }

    @Test
    void nearbyPointsShareAPrefixAndTheBlockHasNineCells() {
        assertThat(Geohash.encode(48.8584, 2.2945, 6)).startsWith(Geohash.encode(48.8590, 2.2950, 4));
        assertThat(Geohash.block("u09tun", 1)).hasSize(9).contains("u09tun");
        assertThat(Geohash.block("u09tun", 2)).hasSize(25);
    }

    @Test
    void theBlockWrapsAcrossTheDateLineAndStopsAtThePoles() {
        String west = Geohash.encode(10, -179.9999, 5);
        Set<String> block = Geohash.block(west, 1);
        assertThat(block.stream().map(c -> Geohash.decode(c).centerLon()).anyMatch(lon -> lon > 179)).isTrue();   // contains cells on the other side
        String polar = Geohash.encode(89.9999, 10, 4);
        assertThat(Geohash.block(polar, 1).size()).isLessThan(9);                                                 // no cells beyond the pole
    }

    @Test
    void rejectsBadInput() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Geohash.encode(91, 0, 5));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Geohash.encode(0, 181, 5));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Geohash.decode("a"));    // 'a' is not in the alphabet
    }

    // ---- distance
    @Test
    void haversineKnownDistances() {
        assertThat(GeoMath.distanceM(51.5074, -0.1278, 48.8566, 2.3522)).isBetween(343_000.0, 345_000.0);          // London - Paris
        assertThat(GeoMath.distanceM(0, 0, 0, 0)).isZero();
        assertThat(GeoMath.distanceM(0, 179.9, 0, -179.9)).isBetween(22_000.0, 23_000.0);                          // across the date line
    }

    // ---- the index against brute force
    private static final long NOW = 1_000_000;

    private void compareWithBruteForce(double centreLat, double centreLon, double spreadDeg, long seed) {
        var idx = new GeoIndex(new MemDirectory(), 30_000);
        Random r = new Random(seed);
        Map<String, double[]> all = new HashMap<>();
        for (int i = 0; i < 3000; i++) {
            double lat = Math.max(-89.99, Math.min(89.99, centreLat + (r.nextDouble() - 0.5) * spreadDeg));
            double lon = centreLon + (r.nextDouble() - 0.5) * spreadDeg;
            if (lon > 180) lon -= 360;
            if (lon < -180) lon += 360;
            all.put("d" + i, new double[] {lat, lon});
            idx.update("d" + i, lat, lon, true, NOW);
        }
        for (int q = 0; q < 60; q++) {
            double lat = Math.max(-89.99, Math.min(89.99, centreLat + (r.nextDouble() - 0.5) * spreadDeg));
            double lon = centreLon + (r.nextDouble() - 0.5) * spreadDeg;
            if (lon > 180) lon -= 360;
            if (lon < -180) lon += 360;
            double radius = 300 + r.nextInt(5000);
            final double qLat = lat, qLon = lon;
            List<String> expected = new ArrayList<>(all.entrySet().stream()
                    .filter(e -> GeoMath.distanceM(qLat, qLon, e.getValue()[0], e.getValue()[1]) <= radius)
                    .sorted(Comparator.comparingDouble(e -> GeoMath.distanceM(qLat, qLon, e.getValue()[0], e.getValue()[1]))).map(Map.Entry::getKey).toList());
            List<String> actual = idx.nearby(lat, lon, radius, Integer.MAX_VALUE, NOW, Set.of()).stream().map(GeoIndex.Hit::id).toList();
            assertThat(actual).as("query %d at %.4f,%.4f r=%.0f", q, lat, lon, radius).containsExactlyElementsOf(expected);
        }
    }

    @Test
    void theIndexFindsExactlyWhatABruteForceScanFindsInACity() { compareWithBruteForce(12.97, 77.59, 0.15, 1); }       // dense: ~15 km square

    @Test
    void theIndexIsExactAtHighLatitudeWhereCellsAreNarrow() { compareWithBruteForce(60.0, 10.75, 0.3, 2); }                 // Oslo: a degree of longitude is half as long

    @Test
    void theIndexIsExactAcrossTheDateLine() { compareWithBruteForce(-17.7, 179.99, 0.3, 3); }                            // Fiji

    @Test
    void aMovingDriverLeavesItsOldCellAndIsFoundInTheNewOne() {
        var dir = new MemDirectory();
        var idx = new GeoIndex(dir, 30_000);
        idx.update("d1", 12.97, 77.59, true, NOW);
        idx.update("d1", 12.99, 77.62, true, NOW + 1000);                    // about 4 km away: another cell
        assertThat(idx.nearby(12.97, 77.59, 500, 5, NOW + 1000, Set.of())).isEmpty();
        assertThat(idx.nearby(12.99, 77.62, 500, 5, NOW + 1000, Set.of())).extracting(GeoIndex.Hit::id).containsExactly("d1");
        assertThat(dir.cells.values().stream().mapToInt(Set::size).sum()).isEqualTo(1);       // filed under exactly one cell
    }

    @Test
    void staleUnavailableExcludedAndRemovedDriversAreNeverReturned() {
        var idx = new GeoIndex(new MemDirectory(), 30_000);
        idx.update("fresh", 12.97, 77.59, true, NOW);
        idx.update("stale", 12.9701, 77.5901, true, NOW - 31_000);
        idx.update("busy", 12.9702, 77.5902, false, NOW);
        idx.update("skip", 12.9703, 77.5903, true, NOW);
        idx.update("gone", 12.9704, 77.5904, true, NOW);
        idx.remove("gone");
        var ids = idx.nearby(12.97, 77.59, 1000, 10, NOW, Set.of("skip")).stream().map(GeoIndex.Hit::id).toList();
        assertThat(ids).containsExactly("fresh");
    }

    @Test
    void resultsAreClosestFirstAndLimited() {
        var idx = new GeoIndex(new MemDirectory(), 30_000);
        for (int i = 1; i <= 10; i++) idx.update("d" + i, 12.97 + i * 0.001, 77.59, true, NOW);
        var hits = idx.nearby(12.97, 77.59, 5000, 3, NOW, Set.of());
        assertThat(hits).extracting(GeoIndex.Hit::id).containsExactly("d1", "d2", "d3");
        assertThat(hits.get(0).distanceM()).isBetween(105.0, 120.0);
    }

    // ---- pricing
    @Test
    void surgeRisesWithDemandOverSupplyAndIsCapped() {
        assertThat(Pricing.surge(0, 0)).isEqualTo(1.0);
        assertThat(Pricing.surge(5, 10)).isEqualTo(1.0);
        assertThat(Pricing.surge(10, 10)).isEqualTo(1.0);
        assertThat(Pricing.surge(15, 10)).isEqualTo(1.3);                    // ratio 1.5: 1 + 0.5 * 0.5 = 1.25, rounded to 1.3
        assertThat(Pricing.surge(30, 10)).isEqualTo(2.0);
        assertThat(Pricing.surge(100, 10)).isEqualTo(3.0);                   // cap
        assertThat(Pricing.surge(4, 0)).isEqualTo(3.0);                      // no drivers at all
    }

    @Test
    void theFareHasAMinimumAndScalesWithDistanceAndSurge() {
        assertThat(Pricing.estimateCents(200, 1.0)).isEqualTo(500);          // minimum fare
        long five = Pricing.estimateCents(5000, 1.0), ten = Pricing.estimateCents(10_000, 1.0);
        assertThat(ten).isGreaterThan(five);
        assertThat(Pricing.estimateCents(5000, 2.0)).isEqualTo(Math.round(five * 2.0));
        assertThat(Pricing.etaSeconds(5000)).isBetween(700, 800);            // 6.5 km road at 30 km/h
    }
}
