package com.jkbootup.proximity.friends.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.proximity.friends.core.Geo.Spot;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Attacks on the approximate position, written as tests. */
class PrivacyTest {
    private static final Spot HOME = new Spot(48.2031, 11.6057);

    private static Spot anywhere(Random r) { return new Spot(Math.toDegrees(Math.asin(2 * r.nextDouble() - 1)), r.nextDouble() * 360 - 180); }

    @Test
    void aSnappedPositionIsNeverFurtherAwayThanHalfTheDiagonalOfACell() {
        Random r = new Random(1);
        double worst = 0;
        for (int i = 0; i < 50_000; i++) { Spot s = anywhere(r); worst = Math.max(worst, Geo.distance(s, Geo.snap(s, 1_000))); }
        assertThat(worst).isBetween(600.0, 760.0);
    }

    @Test
    void averagingManyNoisyPositionsFindsTheHomeAndAveragingSnappedOnesDoesNot() {
        Random r = new Random(2);
        double lat = 0, lng = 0;
        Set<Spot> snapped = new HashSet<>();
        int n = 5_000;
        for (int i = 0; i < n; i++) {
            lat += HOME.lat() + r.nextGaussian() * 0.0045;                // noise of about 500 m in each direction
            lng += HOME.lng() + r.nextGaussian() * 0.0067;
            snapped.add(Geo.snap(HOME, 1_000));
        }
        assertThat(Geo.distance(HOME, new Spot(lat / n, lng / n))).isLessThan(30);
        assertThat(snapped).hasSize(1);
        assertThat(Geo.distance(HOME, snapped.iterator().next())).isGreaterThan(100);
    }

    @Test
    void measuringTheDistanceFromThreeSidesFindsTheCentreOfTheCellAndNotThePerson() {
        // The attacker claims to be at many spots and reads the distance each time; the best fit is where all distances agree.
        Spot shown = Geo.snap(HOME, 1_000);
        Spot[] from = {new Spot(48.22, 11.60), new Spot(48.19, 11.63), new Spot(48.19, 11.58)};
        Spot best = null;
        double least = Double.MAX_VALUE;
        for (double a = 48.19; a < 48.22; a += 0.0002)
            for (double o = 11.58; o < 11.63; o += 0.0002) {
                double error = 0;
                for (Spot f : from) error += Math.abs(Geo.distance(f, new Spot(a, o)) - Geo.distance(f, shown));
                if (error < least) { least = error; best = new Spot(a, o); }
            }
        assertThat(Geo.distance(best, shown)).isLessThan(30);
        assertThat(Geo.distance(best, HOME)).isGreaterThan(100);
    }

    @Test
    void cellsAreAboutAsWideAsHighInEveryLatitudeAndWorkAtThePoles() {
        for (double lat : new double[] {0, 48, 70, 85}) {
            Set<Double> columns = new HashSet<>();
            double span = 20_000 / (111_195 * Math.cos(Math.toRadians(lat)));       // 20 km to the east
            for (int i = 0; i < 4_000; i++) columns.add(Geo.snap(new Spot(lat, span * i / 4_000), 1_000).lng());
            assertThat(columns.size()).as("latitude %s", lat).isBetween(19, 23);
        }
        for (Spot s : new Spot[] {new Spot(90, 180), new Spot(-90, -180), new Spot(0, 180)}) assertThat(Geo.distance(s, Geo.snap(s, 1_000))).isLessThan(760);
    }

    @Test
    void impossiblePositionsAreRefused() {
        assertThatThrownBy(() -> new Spot(Double.NaN, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Spot(0, 180.1)).isInstanceOf(IllegalArgumentException.class);
    }
}
