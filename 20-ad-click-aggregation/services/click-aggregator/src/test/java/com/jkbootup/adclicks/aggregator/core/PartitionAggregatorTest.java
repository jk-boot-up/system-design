package com.jkbootup.adclicks.aggregator.core;

import static com.jkbootup.adclicks.aggregator.core.Clicks.T0;
import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.adclicks.aggregator.core.Checkpoint.AdMinute;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.Rejection;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.Tally;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PartitionAggregatorTest {
    private static final long DELAY = 30_000;

    private static PartitionAggregator fresh() {
        return resumed(0, PartitionAggregator.NO_TIME, PartitionAggregator.NO_TIME);
    }

    private static PartitionAggregator resumed(long offset, long watermark, long maxReceived) {
        return new PartitionAggregator(0, 1, offset, watermark, maxReceived, Rules.DEFAULT, DELAY, new HotAds(new CountMinSketch(2719, 5), 50));
    }

    @Test
    void clicksAreCountedInTheMinuteTheyHappenedNotTheMinuteTheyArrived() {
        PartitionAggregator p = fresh();
        p.accept(0, Clicks.received(Clicks.at("a", "acme.shoes", "anna", T0 + 59_000), T0 + 65_000));
        p.accept(1, Clicks.at("b", "acme.shoes", "ben", T0 + 61_000));
        assertThat(p.drain().valid()).containsOnly(Map.entry(new AdMinute(T0, "acme.shoes"), new Tally(1, 500_000)),
                Map.entry(new AdMinute(T0 + 60_000, "acme.shoes"), new Tally(1, 500_000)));
    }

    @Test
    void aWindowClosesExactlyWhenTheWatermarkReachesItsEnd() {
        PartitionAggregator p = fresh();
        p.accept(0, Clicks.at("a", "acme.shoes", "anna", T0 + 60_000 + DELAY - 1));                         // watermark is one millisecond before the end
        assertThat(p.accept(1, Clicks.received(Clicks.at("b", "acme.shoes", "ben", T0 + 10_000), T0 + 90_000))).isEqualTo(Verdict.VALID);
        p.accept(2, Clicks.at("c", "acme.shoes", "cleo", T0 + 60_000 + DELAY));
        assertThat(p.watermark()).isEqualTo(T0 + 60_000);
        assertThat(p.accept(3, Clicks.received(Clicks.at("d", "acme.shoes", "dora", T0 + 10_000), T0 + 90_001))).isEqualTo(Verdict.LATE);
    }

    @Test
    void lateClicksAreKeptCountedAndNotBilled() {
        PartitionAggregator p = fresh();
        p.accept(0, Clicks.at("a", "acme.shoes", "anna", T0 + 600_000));
        p.accept(1, Clicks.received(Clicks.at("b", "acme.shoes", "ben", T0), T0 + 600_000));
        Checkpoint c = p.drain();
        assertThat(c.clicks()).isEqualTo(1);
        assertThat(c.rejected()).containsOnly(Map.entry(new Rejection(T0, "acme.shoes", Verdict.LATE), 1L));
    }

    @Test
    void aPhoneWhoseClockRunsAYearAheadDoesNotCloseWindows() {
        PartitionAggregator p = fresh();
        long nextYear = T0 + 365L * 24 * 3600 * 1000;
        p.accept(0, new Click("a", "acme.shoes", "anna", "ip", Clicks.PHONE, T0 - 5_000, nextYear, T0, 1));
        assertThat(p.watermark()).isEqualTo(T0 - DELAY);
        assertThat(p.accept(1, Clicks.at("b", "acme.shoes", "ben", T0 + 100))).isEqualTo(Verdict.VALID);
    }

    @Test
    void aQuietPartitionStillClosesItsWindowsAndTheWatermarkNeverGoesBack() {
        PartitionAggregator p = fresh();
        p.accept(0, Clicks.at("a", "acme.shoes", "anna", T0));
        p.idle(T0 + 300_000, 5_000);
        assertThat(p.watermark()).isEqualTo(T0 + 300_000 - 5_000 - DELAY);
        p.accept(1, Clicks.at("b", "acme.shoes", "ben", T0 + 200_000));
        p.idle(T0 + 100_000, 5_000);
        assertThat(p.watermark()).isEqualTo(T0 + 265_000);
    }

    @Test
    void anUnreadableRecordTakesItsPlaceAndDoesNotStopThePartition() {
        PartitionAggregator p = fresh();
        p.accept(0, Clicks.at("a", "acme.shoes", "anna", T0));
        p.acceptPoison(1, "not JSON", new byte[] {1, 2});
        p.accept(2, Clicks.at("b", "acme.shoes", "ben", T0));
        Checkpoint c = p.drain();
        assertThat(c.nextOffset()).isEqualTo(3);
        assertThat(c.clicks()).isEqualTo(2);
        assertThat(c.poison()).singleElement().extracting(Checkpoint.Poison::offset).isEqualTo(1L);
    }

    @ParameterizedTest
    @ValueSource(longs = {11, 12, 13})
    void everyRecordGetsExactlyOneVerdict(long seed) {
        List<Click> log = Clicks.mixedLog(seed, 20_000, 0.1);
        PartitionAggregator p = fresh();
        for (int i = 0; i < log.size(); i++) p.accept(i, log.get(i));
        Checkpoint c = p.drain();
        assertThat(c.clicks() + c.rejected().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(log.size());
        assertThat(c.rejected().keySet()).extracting(Rejection::verdict)
                .contains(Verdict.DUPLICATE, Verdict.LATE, Verdict.BOT_AGENT, Verdict.REPEAT_CLICKER);
    }

    /**
     * The process is killed at random moments, between a checkpoint and the next. The saved counts must be the same as without any crash.
     * The "database" here is two maps and three numbers, saved together.
     */
    @ParameterizedTest
    @ValueSource(longs = {21, 22, 23, 24, 25})
    void crashesAtRandomPlacesChangeNoCount(long seed) {
        List<Click> log = Clicks.mixedLog(seed, 60_000, 0.05);
        Map<Object, Long> steady = new HashMap<>(), crashing = new HashMap<>();
        PartitionAggregator p = fresh();
        for (int i = 0; i < log.size(); i++) p.accept(i, log.get(i));
        save(p.drain(), steady);

        Random random = new Random(seed);
        long savedOffset = 0, savedWatermark = PartitionAggregator.NO_TIME, savedReceived = PartitionAggregator.NO_TIME;
        int crashes = 0;
        while (savedOffset < log.size()) {
            PartitionAggregator q = resumed(savedOffset, savedWatermark, savedReceived);
            int i = 0;
            if (savedOffset > 0) while (log.get(i).receivedAt() < savedReceived - Rules.DEFAULT.memoryMs()) i++;
            long dieAt = savedOffset + 2_000 + random.nextInt(12_000);
            for (; i < log.size() && i < dieAt; i++) {
                q.accept(i, log.get(i));
                if (i >= savedOffset && random.nextInt(1_500) == 0) {
                    Checkpoint c = q.drain();
                    save(c, crashing);
                    savedOffset = c.nextOffset();
                    savedWatermark = c.watermark();
                    savedReceived = c.maxReceivedAt();
                }
            }
            if (i == log.size()) {
                Checkpoint c = q.drain();
                save(c, crashing);
                savedOffset = c.nextOffset();
            } else {
                crashes++;                                  // whatever q still held is gone
            }
        }
        assertThat(crashes).isGreaterThan(2);
        assertThat(crashing).isEqualTo(steady);
    }

    private static void save(Checkpoint c, Map<Object, Long> table) {
        c.valid().forEach((k, t) -> {
            table.merge(k, t.clicks(), Long::sum);
            table.merge(List.of("spend", k), t.spendMicros(), Long::sum);
        });
        c.rejected().forEach((k, n) -> table.merge(k, n, Long::sum));
    }

    /** Someone keeps a token and sends it again and again. Whatever the delay, at most one of the copies is billed. */
    @Test
    void aTokenCannotBeBilledTwiceHoweverLongSomeoneWaits() {
        for (long wait = 1_000; wait < 30 * 60_000; wait += 7_000) {
            PartitionAggregator p = fresh();
            long issued = T0, offset = 0;
            Click clicked = new Click("kept", "acme.shoes", "mallory", "ip", Clicks.PHONE, issued, issued + 1_000, issued + 1_000, 1);
            p.accept(offset++, clicked);
            for (long t = 1_000; t < wait; t += 5_000) p.accept(offset++, Clicks.at("x" + t, "acme.shoes", "d" + t, issued + t));
            // The copy claims the latest event time that is still inside the life of the impression.
            long claimed = Math.min(issued + Rules.DEFAULT.impressionTtlMs(), issued + 1_000 + wait);
            Click copy = new Click("kept", "acme.shoes", "mallory", "ip", Clicks.PHONE, issued, claimed, issued + 1_000 + wait, 1);
            assertThat(p.accept(offset, copy)).as("copy after %d s", wait / 1000).isNotEqualTo(Verdict.VALID);
        }
    }
}
