package com.jkbootup.adclicks.aggregator.replay;

import static com.jkbootup.adclicks.aggregator.core.Clicks.T0;
import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.adclicks.aggregator.core.Checkpoint;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.Rejection;
import com.jkbootup.adclicks.aggregator.core.Click;
import com.jkbootup.adclicks.aggregator.core.Clicks;
import com.jkbootup.adclicks.aggregator.core.CountMinSketch;
import com.jkbootup.adclicks.aggregator.core.HotAds;
import com.jkbootup.adclicks.aggregator.core.PartitionAggregator;
import com.jkbootup.adclicks.aggregator.core.Rules;
import com.jkbootup.adclicks.aggregator.core.Verdict;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RecountTest {
    private static Recount recount(List<Click> log, long from, long to) {
        Recount r = new Recount(from, to, Rules.DEFAULT, 50);
        log.forEach(r::survey);
        log.forEach(r::count);
        return r;
    }

    private static Checkpoint stream(List<Click> log) {
        PartitionAggregator p = new PartitionAggregator(0, 1, 0, PartitionAggregator.NO_TIME, PartitionAggregator.NO_TIME, Rules.DEFAULT, 30_000,
                new HotAds(new CountMinSketch(64, 2), 5));
        for (int i = 0; i < log.size(); i++) p.accept(i, log.get(i));
        return p.drain();
    }

    /** Two ways to the same number. Any other difference between them would be a bug in one of them. */
    @ParameterizedTest
    @ValueSource(longs = {31, 32, 33, 34})
    void theReplayCountsWhatTheStreamCountedPlusTheLateClicks(long seed) {
        List<Click> log = Clicks.mixedLog(seed, 20_000, 0.05);
        Checkpoint live = stream(log);
        Recount again = recount(log, T0 - 3_600_000, T0 + 3_600_000);
        long late = live.rejected().entrySet().stream().filter(e -> e.getKey().verdict() == Verdict.LATE).mapToLong(java.util.Map.Entry::getValue).sum();
        assertThat(late).isPositive();
        assertThat(again.clicks()).isEqualTo(live.clicks() + late);
        assertThat(again.inRange()).isEqualTo(log.size());
    }

    @Test
    void withoutLateClicksEveryMinuteOfEveryAdIsEqual() {
        List<Click> log = Clicks.mixedLog(41, 20_000, 0);
        Checkpoint live = stream(log);
        Recount again = recount(log, T0 - 3_600_000, T0 + 3_600_000);
        assertThat(again.valid).isEqualTo(live.valid());
        assertThat(again.rejected).isEqualTo(live.rejected());
    }

    @Test
    void aDeviceThatClicksSixtyDifferentAdsIsNotBilledForAnyOfThem() {
        List<Click> log = new java.util.ArrayList<>();
        for (int i = 0; i < 60; i++) log.add(Clicks.at("f" + i, "acme.ad-" + i, "farm", T0 + i * 1_000));
        for (int i = 0; i < 50; i++) log.add(Clicks.at("p" + i, "acme.ad-" + i, "person", T0 + i * 1_000));
        assertThat(stream(log).clicks()).as("no partition can see it").isEqualTo(110);
        Recount r = recount(log, T0, T0 + 60_000);
        assertThat(r.clicks()).isEqualTo(50);
        assertThat(r.rejected).containsEntry(new Rejection(T0, "acme.ad-55", Verdict.DEVICE_FARM), 1L);
    }

    @Test
    void onlyTheMinutesOfTheRangeAreCountedButCopiesOutsideAreRecognised() {
        Click inside = Clicks.at("a", "acme.shoes", "anna", T0 + 59_999);
        Click copyThatClaimsTheNextMinute = new Click("a", "acme.shoes", "anna", "ip", Clicks.PHONE, inside.issuedAt(), T0 + 60_000, T0 + 61_000, 500_000);
        Recount first = recount(List.of(inside, copyThatClaimsTheNextMinute), T0, T0 + 60_000);
        Recount next = recount(List.of(inside, copyThatClaimsTheNextMinute), T0 + 60_000, T0 + 120_000);
        assertThat(first.clicks()).isEqualTo(1);
        assertThat(next.clicks()).isZero();
    }
}
