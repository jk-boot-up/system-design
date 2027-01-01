package com.jkbootup.adclicks.aggregator.core;

import static com.jkbootup.adclicks.aggregator.core.Clicks.T0;
import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.adclicks.aggregator.core.SplitTable.AdSplit;
import com.jkbootup.adclicks.aggregator.core.SplitTable.Version;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SketchAndSplitTest {
    private static final int PARTITIONS = 8;

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3})
    void theSketchNeverCountsTooLowAndStaysInsideItsBound(long seed) {
        CountMinSketch sketch = CountMinSketch.forError(0.001, 0.01);
        Map<String, Integer> exact = new HashMap<>();
        Random random = new Random(seed);
        for (int i = 0; i < 300_000; i++) {
            String ad = "ad-" + (int) Math.pow(200_000, random.nextDouble());
            exact.merge(ad, 1, Integer::sum);
            sketch.add(Hash64.of(ad));
        }
        int outside = 0;
        for (var e : exact.entrySet()) {
            int estimate = sketch.estimate(Hash64.of(e.getKey()));
            assertThat(estimate).isGreaterThanOrEqualTo(e.getValue());
            if (estimate - e.getValue() > sketch.errorBound()) outside++;
        }
        assertThat(outside).isLessThanOrEqualTo(exact.size() / 100);
        assertThat(sketch.bytes()).isLessThan(60_000);
    }

    @Test
    void theHottestAdsAreFoundAmongVeryMany() {
        HotAds hot = new HotAds(CountMinSketch.forError(0.001, 0.01), 20);
        Random random = new Random(7);
        for (int i = 0; i < 200_000; i++) {
            String ad = i % 10 == 0 ? "acme.star" : i % 25 == 0 ? "acme.second" : "acme.tail-" + random.nextInt(100_000);
            hot.add(ad, T0 + i / 20);                       // 200,000 clicks in one pane of ten seconds
        }
        assertThat(hot.takeCompleted()).isNull();
        hot.add("acme.next", T0 + 10_000);
        List<HotAds.Load> loads = hot.takeCompleted();
        assertThat(loads).hasSizeLessThanOrEqualTo(20).extracting(HotAds.Load::adId).startsWith("acme.star", "acme.second");
        assertThat(loads.getFirst().clicksPerSecond()).isBetween(2_000.0, 2_020.0);
        assertThat(hot.takeCompleted()).as("handed out once").isNull();
    }

    /** The collector tests the same values: if the two ever differ, clicks go to a partition whose owner does not expect them. */
    @ParameterizedTest
    @CsvSource({"acme.shoes, 34db32a2a60b15c0, 0", "globex.anvil, 514f115951f21d0e, 6"})
    void theHashIsFixed(String text, String hash, int home) {
        assertThat(Long.toHexString(Hash64.of(text))).isEqualTo(hash);
        assertThat(Routing.home(text, PARTITIONS)).isEqualTo(home);
    }

    @Test
    void aSplitAdKeepsEachDeviceOnOnePartitionAndUsesAllOfThem() {
        Set<Integer> used = new HashSet<>();
        for (int d = 0; d < 1_000; d++) {
            int p = Routing.partition("acme.shoes", "device-" + d, 4, PARTITIONS);
            assertThat(Routing.partition("acme.shoes", "device-" + d, 4, PARTITIONS)).isEqualTo(p);
            used.add(p);
        }
        assertThat(used).hasSize(4);
        assertThat(Routing.partition("acme.shoes", "anyone", 1, PARTITIONS)).isEqualTo(Routing.home("acme.shoes", PARTITIONS));
    }

    @Test
    void theAgeOfTheImpressionDecidesTheRouteSoCopiesStayTogether() {
        AdSplit split = new AdSplit("acme.shoes", List.of(new Version(T0, 4), new Version(T0 + 60_000, 8)));
        assertThat(split.splitsAt(T0 - 1)).isEqualTo(1);
        assertThat(split.splitsAt(T0)).isEqualTo(4);
        assertThat(split.splitsAt(T0 + 59_999)).isEqualTo(4);
        assertThat(split.splitsAt(T0 + 60_000)).isEqualTo(8);
    }

    private static SplitPlanner planner() {
        return new SplitPlanner(1_000, PARTITIONS, 10_000, 960_000);
    }

    @ParameterizedTest
    @CsvSource({"900, 0", "1001, 2", "3500, 4", "7000, 8", "90000, 8"})
    void anAdIsSplitByItsRate(double rate, int splits) {
        int home = Routing.home("acme.shoes", PARTITIONS);
        List<AdSplit> plan = planner().plan(home, List.of(new HotAds.Load("acme.shoes", rate)), new SplitTable(), T0);
        if (splits == 0) assertThat(plan).isEmpty();
        else assertThat(plan).containsExactly(new AdSplit("acme.shoes", List.of(new Version(T0 + 10_000, splits))));
    }

    @Test
    void onlyTheHomePartitionDecides() {
        int other = (Routing.home("acme.shoes", PARTITIONS) + 1) % PARTITIONS;
        assertThat(planner().plan(other, List.of(new HotAds.Load("acme.shoes", 50_000)), new SplitTable(), T0)).isEmpty();
    }

    @Test
    void anAdIsPutTogetherAgainOnlyAfterItWasCalmForAMinute() {
        int home = Routing.home("acme.shoes", PARTITIONS);
        SplitPlanner planner = planner();
        SplitTable table = new SplitTable();
        table.put(new AdSplit("acme.shoes", List.of(new Version(T0 - 600_000, 8))));
        List<HotAds.Load> calm = List.of(new HotAds.Load("acme.shoes", 10)), busy = List.of(new HotAds.Load("acme.shoes", 900));
        for (int i = 0; i < 5; i++) assertThat(planner.plan(home, calm, table, T0 + i * 10_000)).isEmpty();
        assertThat(planner.plan(home, busy, table, T0 + 50_000)).as("a busy pane starts the wait again").isEmpty();
        for (int i = 0; i < 5; i++) assertThat(planner.plan(home, List.of(), table, T0 + 60_000 + i * 10_000)).isEmpty();
        assertThat(planner.plan(home, List.of(), table, T0 + 110_000)).singleElement()
                .satisfies(s -> assertThat(s.newest()).isEqualTo(1))
                .satisfies(s -> assertThat(s.splitsAt(T0)).as("older impressions keep their route").isEqualTo(8));
    }
}
