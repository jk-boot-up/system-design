package com.jkbootup.proximity.geo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GeometryTest {
    @Test
    void aDegreeOfLatitudeIs111KilometresEverywhereAndADegreeOfLongitudeShrinks() {
        assertThat(Sphere.distance(0, 0, 1, 0)).isCloseTo(111_195, within(1.0));
        assertThat(Sphere.distance(60, 0, 61, 0)).isCloseTo(111_195, within(1.0));
        assertThat(Sphere.distance(0, 0, 0, 1)).isCloseTo(111_195, within(1.0));
        assertThat(Sphere.distance(60, 0, 60, 1)).isCloseTo(55_597, within(5.0));
        assertThat(Sphere.distance(0, 0, 0, 180)).isCloseTo(Sphere.MAX_DISTANCE, within(1e-6));
    }

    @Test
    void walkingADistanceArrivesAtThatDistance() {
        Random r = new Random(1);
        for (int i = 0; i < 2_000; i++) {
            LatLng from = new LatLng(r.nextDouble() * 180 - 90, r.nextDouble() * 360 - 180);
            double metres = Math.pow(10, 6 * r.nextDouble());
            assertThat(Sphere.distance(from, Sphere.walk(from, metres, r.nextDouble() * 360))).isCloseTo(metres, within(0.001 + metres * 1e-6));
        }
    }

    @Test
    void theDistanceToABoxIsNeverMoreThanTheDistanceToAnyPointInItAndIsReached() {
        Random r = new Random(2);
        for (int i = 0; i < 300; i++) {
            double s = r.nextDouble() * 170 - 90, w = r.nextDouble() * 340 - 180;
            GeoBox box = new GeoBox(s, w, s + r.nextDouble() * (90 - s), w + r.nextDouble() * (180 - w));
            double lat = r.nextDouble() * 180 - 90, lng = r.nextDouble() * 360 - 180, d = box.distanceTo(lat, lng), best = Double.MAX_VALUE;
            for (int a = 0; a <= 60; a++)
                for (int b = 0; b <= 60; b++)
                    best = Math.min(best, Sphere.distance(lat, lng, s + (box.north() - s) * a / 60, w + (box.east() - w) * b / 60));
            assertThat(d).isLessThanOrEqualTo(best + 1e-3);
            assertThat(best - d).isLessThan(260_000);                     // the grid of samples is that coarse
        }
    }

    @Test
    void impossibleCoordinatesAreRefused() {
        assertThatThrownBy(() -> new LatLng(90.01, 0)).hasMessageContaining("latitude");
        assertThatThrownBy(() -> new LatLng(0, -181)).hasMessageContaining("longitude");
        assertThatThrownBy(() -> new LatLng(Double.NaN, 0)).hasMessageContaining("latitude");
        assertThatThrownBy(() -> Query.of(0, 0, Double.NaN)).hasMessageContaining("radius");
    }

    // ---- geohash ----

    @Test
    void aGeohashIsWhatTheHalvingByHandGives() {
        // 48.2, 11.6: longitude right, left, left, left, right ... The value was worked out by hand for the first two letters: "u2".
        assertThat(Geohash.encode(48.2, 11.6, 7)).startsWith("u2");
        assertThat(Geohash.encode(0, 0, 3)).isEqualTo("s00");
        assertThat(Geohash.encode(-90, -180, 5)).isEqualTo("00000");
        assertThat(Geohash.encode(90, 180, 5)).isEqualTo("zzzzz");
    }

    @Test
    void decodingGivesTheBoxThatHoldsThePointAndPrefixesNest() {
        Random r = new Random(3);
        for (int i = 0; i < 2_000; i++) {
            double lat = r.nextDouble() * 180 - 90, lng = r.nextDouble() * 360 - 180;
            String full = Geohash.encode(lat, lng, 12);
            for (int n = 1; n <= 12; n++) {
                assertThat(Geohash.encode(lat, lng, n)).isEqualTo(full.substring(0, n));
                assertThat(Geohash.decode(full.substring(0, n)).contains(lat, lng)).isTrue();
            }
        }
        assertThatThrownBy(() -> Geohash.decode("abc")).hasMessageContaining("not a geohash letter: a");
    }

    @Test
    void neighboursTouchTheCellAndWrapAtTheDateLine() {
        List<String> around = Geohash.withNeighbours("xbpbp");           // its eastern side is the 180th meridian
        assertThat(around).hasSize(9).contains("xbpbp").doesNotHaveDuplicates();
        assertThat(around).anyMatch(h -> Geohash.decode(h).west() == -180);
        assertThat(Geohash.withNeighbours(Geohash.encode(90, 0, 4))).hasSize(6);      // no row north of the pole
    }

    @Test
    void twoPlacesTenMetresApartCanHaveNoCommonLetter() {
        String west = Geohash.encode(0.00004, -0.00004, 8), east = Geohash.encode(-0.00004, 0.00004, 8);
        assertThat(west.charAt(0)).isNotEqualTo(east.charAt(0));          // the reason why a prefix alone is never a search
    }

    @Test
    void thePrefixLengthFollowsTheRadiusAndTheLatitude() {
        assertThat(GeohashIndex.prefixLength(Query.of(0, 0, 500))).isEqualTo(6);
        assertThat(GeohashIndex.prefixLength(Query.of(0, 0, 1_000))).isEqualTo(5);      // 6 letters are 611 m high: one metre too many costs a whole letter
        assertThat(GeohashIndex.prefixLength(Query.of(48.2, 0, 5_000))).isEqualTo(4);
        assertThat(GeohashIndex.prefixLength(Query.of(89.99, 0, 500))).isLessThan(4);
        assertThat(GeohashIndex.prefixLength(Query.of(90, 0, 500))).isZero();
    }

    // ---- cells on the cube ----

    @Test
    void aCellKnowsItsLevelParentAndChildren() {
        long leaf = Cell.of(48.2, 11.6);
        assertThat(Cell.level(leaf)).isEqualTo(30);
        for (int l = 29; l >= 0; l--) {
            long parent = Cell.parent(leaf, l);
            assertThat(Cell.level(parent)).isEqualTo(l);
            assertThat(leaf).isBetween(Cell.rangeMin(parent), Cell.rangeMax(parent));
            Set<Long> children = new HashSet<>();
            for (int k = 0; k < 4; k++) { long c = Cell.child(parent, k); assertThat(Cell.parent(c, l)).isEqualTo(parent); children.add(c); }
            assertThat(children).hasSize(4).contains(Cell.parent(leaf, l + 1));
        }
        assertThatThrownBy(() -> Cell.parent(Cell.parent(leaf, 5), 6)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void everyCellHoldsItsPointAndIsAtDistanceZeroFromIt() {
        Random r = new Random(4);
        for (int i = 0; i < 2_000; i++) {
            double lat = r.nextDouble() * 180 - 90, lng = r.nextDouble() * 360 - 180;
            for (int l : new int[] {0, 3, 11, 20}) assertThat(Cell.angleTo(Cell.of(lat, lng, l), Cell.vector(lat, lng))).isLessThan(1e-12);
        }
    }

    @Test
    void theHilbertCurveNeverJumps() {
        // Walk all 4^6 cells of one face at level 6: each cell must share a side, that is two corners, with the one before it.
        long cell = Cell.parent(Cell.rangeMin(Cell.face(0)), 6), step = Long.lowestOneBit(cell) * 2;
        for (int k = 1; k < 4_096; k++, cell += step) {
            Set<String> shared = corners(cell);
            shared.retainAll(corners(cell + step));
            assertThat(shared).as("step %d", k).hasSize(2);
        }
    }

    private static Set<String> corners(long cell) {
        Set<String> out = new HashSet<>();
        for (LatLng c : Cell.corners(cell)) out.add("%.9f %.9f".formatted(c.lat() + 0.0, c.lng() + 0.0).replace("-0.000000000", "0.000000000"));
        return out;
    }

    @Test
    void cellsOfOneLevelHaveNearlyTheSameSizeEverywhereAndGeohashCellsDoNot() {
        Random r = new Random(5);
        double min = Double.MAX_VALUE, max = 0;
        for (int i = 0; i < 20_000; i++) {
            LatLng at = new LatLng(Math.toDegrees(Math.asin(2 * r.nextDouble() - 1)), r.nextDouble() * 360 - 180);
            List<LatLng> c = Cell.corners(Cell.of(at.lat(), at.lng(), 12));
            // Area from the two diagonals and the sides, good enough for a cell of 2 km: product of the diagonals times half the sine between them.
            double a = Sphere.distance(c.get(0), c.get(1)), b = Sphere.distance(c.get(1), c.get(2)), p = Sphere.distance(c.get(0), c.get(2)), q = Sphere.distance(c.get(1), c.get(3));
            double sine = Math.sqrt(Math.max(0, 1 - Math.pow((p * p - q * q) / (4 * a * b), 2)));
            min = Math.min(min, a * b * sine);
            max = Math.max(max, a * b * sine);
        }
        assertThat(max / min).isBetween(1.8, 2.2);
        double equator = Geohash.widthDegrees(6), north = equator * Math.cos(Math.toRadians(80));
        assertThat(equator / north).isGreaterThan(5.7);
    }

    // ---- covering a circle ----

    @Test
    void theQuickComparisonOfCellAndCircleAgreesWithTheExactAngles() {
        Random r = new Random(12);
        int[] seen = new int[3];
        for (int i = 0; i < 60_000; i++) {
            LatLng c = new LatLng(Math.toDegrees(Math.asin(2 * r.nextDouble() - 1)), r.nextDouble() * 360 - 180);
            double radius = Math.pow(10, 1 + 5.7 * r.nextDouble()), angle = radius / Sphere.RADIUS_METRES;
            LatLng near = Sphere.walk(c, radius * 2 * r.nextDouble(), r.nextDouble() * 360);
            int level = Math.clamp((int) (Math.log(1e7 / radius) / Math.log(2)) + r.nextInt(7) - 3, 0, 30);
            long cell = Cell.of(near.lat(), near.lng(), level);
            double[] p = Cell.vector(c.lat(), c.lng());
            double nearest = Cell.angleTo(cell, p), farthest = Cell.farthestAngle(cell, p);
            if (Math.abs(nearest - angle) < 1e-12 || Math.abs(farthest - angle) < 1e-12) continue;
            Cell.Relation want = nearest > angle ? Cell.Relation.OUTSIDE : farthest <= angle ? Cell.Relation.INSIDE : Cell.Relation.TOUCHES;
            assertThat(Cell.relation(cell, p, angle)).as("%s %s level %s", c, radius, level).isEqualTo(want);
            seen[want.ordinal()]++;
        }
        for (int n : seen) assertThat(n).isGreaterThan(3_000);
    }

    @Test
    void aCoverNeverLeavesAGapAndRespectsItsBudget() {
        Random r = new Random(6);
        for (int i = 0; i < 1_500; i++) {
            LatLng c = new LatLng(Math.toDegrees(Math.asin(2 * r.nextDouble() - 1)), r.nextDouble() * 360 - 180);
            double radius = Math.pow(10, 1 + 6 * r.nextDouble());
            int budget = 6 + r.nextInt(40);
            List<Long> cover = CellIndex.cover(c, radius, budget);
            assertThat(cover.size()).isBetween(1, budget);
            for (int k = 0; k < 20; k++) {
                LatLng p = Sphere.walk(c, radius * Math.sqrt(r.nextDouble()) * 0.999999, r.nextDouble() * 360);
                long leaf = Cell.of(p.lat(), p.lng());
                assertThat(cover).anyMatch(x -> leaf >= Cell.rangeMin(x) && leaf <= Cell.rangeMax(x));
            }
        }
    }

    @Test
    void moreCellsFollowTheCircleMoreClosely() {
        double few = area(CellIndex.cover(new LatLng(48.2, 11.6), 2_000, 6)), many = area(CellIndex.cover(new LatLng(48.2, 11.6), 2_000, 64));
        assertThat(many).isLessThan(few);
    }

    private static double area(List<Long> cover) { return cover.stream().mapToDouble(c -> Math.pow(4, -Cell.level(c))).sum(); }

    @Test
    void neighbouringCellsBecomeOneRange() {
        long parent = Cell.of(48.2, 11.6, 10);
        List<CellIndex.Range> one = CellIndex.ranges(List.of(Cell.child(parent, 2), Cell.child(parent, 0), Cell.child(parent, 1), Cell.child(parent, 3)));
        assertThat(one).containsExactly(new CellIndex.Range(Cell.rangeMin(parent), Cell.rangeMax(parent)));
        assertThat(CellIndex.ranges(List.of(Cell.child(parent, 0), Cell.child(parent, 2)))).hasSize(2);
    }
}
