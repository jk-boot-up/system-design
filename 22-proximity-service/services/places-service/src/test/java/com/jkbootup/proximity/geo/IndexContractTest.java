package com.jkbootup.proximity.geo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.proximity.world.World;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** The same questions to every index. The full scan has no idea to get wrong, so it is the judge. */
class IndexContractTest {
    static Stream<SpatialIndex> indexes() {
        return Stream.of(new GeohashIndex(), new QuadtreeIndex(), new QuadtreeIndex(4), new CellIndex(), new CellIndex(6), new CellIndex(64));
    }

    private static List<Point> world(int n) {
        List<Point> out = new ArrayList<>();
        World.generate(n, 22, s -> out.add(new Point(out.size() + 1, s.lat(), s.lng(), World.CATEGORIES.indexOf(s.category()), 1)));
        return out;
    }

    private static LatLng anywhere(Random r) { return new LatLng(Math.toDegrees(Math.asin(2 * r.nextDouble() - 1)), r.nextDouble() * 360 - 180); }

    private static void sameAnswers(SpatialIndex index, SpatialIndex scan, Query q) {
        Answer got = index.within(q), want = scan.within(q);
        assertThat(got.matched()).as("%s %s", index.name(), q).isEqualTo(want.matched());
        assertThat(got.hits()).as("%s %s", index.name(), q).isEqualTo(want.hits());
    }

    @ParameterizedTest @MethodSource("indexes")
    void findsExactlyWhatAFullScanFinds(SpatialIndex index) {
        ScanIndex scan = new ScanIndex();
        for (Point p : world(20_000)) { index.put(p); scan.put(p); }
        Random r = new Random(7);
        double[] radii = {1, 50, 500, 2_000, 12_000, 50_000, 900_000};
        for (World.Region region : World.REGIONS)
            for (double radius : radii)
                for (int i = 0; i < 6; i++) sameAnswers(index, scan, new Query(World.around(region, r), radius, 1_000_000, i % 2 == 0 ? Query.ANY : r.nextInt(8)));
    }

    @ParameterizedTest @MethodSource("indexes")
    void isRightAnywhereOnTheGlobeAndForCirclesOfAnySize(SpatialIndex index) {
        ScanIndex scan = new ScanIndex();
        Random r = new Random(8);
        for (int i = 1; i <= 3_000; i++) { LatLng a = anywhere(r); Point p = Point.of(i, a.lat(), a.lng()); index.put(p); scan.put(p); }
        for (int i = 0; i < 400; i++) sameAnswers(index, scan, new Query(anywhere(r), Math.pow(10, 3 + 4.3 * r.nextDouble()), 1_000_000, Query.ANY));
    }

    @ParameterizedTest @MethodSource("indexes")
    void seesAcrossTheDateLineAndOverThePoles(SpatialIndex index) {
        index.put(Point.of(1, 0, 179.999));
        index.put(Point.of(2, 0, -179.999));
        index.put(Point.of(3, 89.99, 0));
        index.put(Point.of(4, 89.99, 180));
        index.put(Point.of(5, -90, 77));
        assertThat(ids(index.within(Query.of(0, 180, 200)))).containsExactlyInAnyOrder(1L, 2L);        // equally far, up to the last bit
        assertThat(ids(index.within(Query.of(0, -179.9995, 300)))).containsExactly(2L, 1L);
        assertThat(ids(index.within(Query.of(90, 12, 1_200)))).containsExactlyInAnyOrder(3L, 4L);
        assertThat(ids(index.within(Query.of(-89.999, -100, 200)))).containsExactly(5L);
    }

    @ParameterizedTest @MethodSource("indexes")
    void nearestGivesTheSameListAsSortingTheWholeWorld(SpatialIndex index) {
        ScanIndex scan = new ScanIndex();
        for (Point p : world(5_000)) { index.put(p); scan.put(p); }
        Random r = new Random(9);
        for (World.Region region : World.REGIONS)
            for (int k : new int[] {1, 10, 200}) {
                Query q = new Query(World.around(region, r), 2_000_000, k, Query.ANY);
                assertThat(index.nearest(q).hits()).as("%s %s", index.name(), q).isEqualTo(scan.within(q).hits());
            }
    }

    @ParameterizedTest @MethodSource("indexes")
    void keepsUpWithPointsThatAppearMoveAndDisappear(SpatialIndex index) {
        ScanIndex scan = new ScanIndex();
        Random r = new Random(10);
        for (int i = 0; i < 30_000; i++) {
            long id = r.nextInt(3_000);
            if (r.nextInt(3) == 0) assertThat(index.remove(id)).isEqualTo(scan.remove(id));
            else {
                LatLng at = World.around(World.VELMORA, r);
                Point p = Point.of(id, at.lat(), at.lng());
                index.put(p);
                scan.put(p);
            }
            if (i % 1_000 == 0) sameAnswers(index, scan, new Query(World.VELMORA.centre(), 3_000, 100_000, Query.ANY));
        }
        assertThat(index.size()).isEqualTo(scan.size());
        if (index instanceof QuadtreeIndex q) q.checkInvariants();
    }

    @ParameterizedTest @MethodSource("indexes")
    void acceptsThousandsOfPointsAtOneSpot(SpatialIndex index) {
        for (int i = 1; i <= 3_000; i++) index.put(Point.of(i, 48.2, 11.6));
        assertThat(index.within(Query.of(48.2, 11.6, 1)).matched()).isEqualTo(3_000);
        for (int i = 1; i <= 2_999; i++) assertThat(index.remove(i)).isTrue();
        assertThat(ids(index.within(Query.of(48.2, 11.6, 1)))).containsExactly(3_000L);
    }

    @ParameterizedTest @MethodSource("indexes")
    void theLimitKeepsTheNearestAndStillCountsAll(SpatialIndex index) {
        for (int i = 1; i <= 100; i++) { LatLng p = Sphere.walk(new LatLng(10, 10), i * 10, i * 37); index.put(Point.of(i, p.lat(), p.lng())); }
        Answer a = index.within(new Query(new LatLng(10, 10), 505, 5, Query.ANY));
        assertThat(ids(a)).containsExactly(1L, 2L, 3L, 4L, 5L);
        assertThat(a.matched()).isEqualTo(50);
    }

    @ParameterizedTest @MethodSource("indexes")
    void aSearchNeverSeesAMovingPointTwiceOrNotAtAll(SpatialIndex index) throws Exception {
        // 40 points jump between two spots 4 km apart; every circle holds both spots, so every search must count exactly 40.
        LatLng a = World.VELMORA.centre(), b = Sphere.walk(a, 4_000, 60);
        for (int i = 0; i < 40; i++) index.put(Point.of(i, a.lat(), a.lng()));
        AtomicBoolean stop = new AtomicBoolean();
        try (var pool = Executors.newFixedThreadPool(5)) {
            Future<?> writer = pool.submit(() -> {
                Random r = new Random(11);
                for (int i = 0; i < 40_000; i++) { LatLng to = r.nextBoolean() ? a : b; index.put(Point.of(r.nextInt(40), to.lat(), to.lng())); }
                stop.set(true);
            });
            Callable<Integer> reader = () -> {
                int wrong = 0;
                do {
                    Answer x = index.within(Query.of(a.lat(), a.lng(), 10_000));
                    if (x.matched() != 40 || new HashSet<>(ids(x)).size() != 40) wrong++;
                } while (!stop.get());
                return wrong;
            };
            for (Future<Integer> f : pool.invokeAll(List.of(reader, reader, reader))) assertThat(f.get()).isZero();
            writer.get();
        }
    }

    @ParameterizedTest @MethodSource("indexes")
    void anImpossiblePositionChangesNothing(SpatialIndex index) {
        index.put(Point.of(1, 5, 5));
        assertThatThrownBy(() -> index.put(Point.of(1, 91, 5))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> index.put(Point.of(2, Double.NaN, 5))).isInstanceOf(IllegalArgumentException.class);
        assertThat(ids(index.within(Query.of(5, 5, 10)))).containsExactly(1L);
        assertThat(index.size()).isEqualTo(1);
    }

    private static List<Long> ids(Answer a) { return a.hits().stream().map(h -> h.point().id()).toList(); }
}
