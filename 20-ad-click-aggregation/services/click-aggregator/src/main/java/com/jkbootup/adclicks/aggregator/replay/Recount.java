package com.jkbootup.adclicks.aggregator.replay;

import com.jkbootup.adclicks.aggregator.core.Adjudicator;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.AdMinute;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.Rejection;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.Tally;
import com.jkbootup.adclicks.aggregator.core.Click;
import com.jkbootup.adclicks.aggregator.core.Hash64;
import com.jkbootup.adclicks.aggregator.core.LongCounter;
import com.jkbootup.adclicks.aggregator.core.PartitionAggregator;
import com.jkbootup.adclicks.aggregator.core.Rules;
import com.jkbootup.adclicks.aggregator.core.Verdict;
import java.util.HashMap;
import java.util.Map;

/**
 * Counts a closed range of event time again. It uses the same rules as the stream, with two differences that only someone who reads the
 * whole log can afford: nothing is late, and a device can be judged by what it did on <em>all</em> ads, not only on those of one partition.
 *
 * <p>The log is read twice: {@link #survey} for every record, then {@link #count} for every record in the same order. The result depends
 * only on the log, so running it again gives the same numbers.
 */
final class Recount {
    private final long from, to;
    private final int adsPerDevice;
    private final Adjudicator adjudicator;
    private final LongCounter pairs = new LongCounter(1 << 16), adsOfDevice = new LongCounter(1 << 16);
    final Map<AdMinute, Tally> valid = new HashMap<>();
    final Map<Rejection, Long> rejected = new HashMap<>();
    private long inRange;

    /** @param adsPerDevice a device that clicks more different ads than this in the range is a click farm; none of its clicks are billed */
    Recount(long from, long to, Rules rules, int adsPerDevice) {
        this.from = from;
        this.to = to;
        this.adsPerDevice = adsPerDevice;
        this.adjudicator = Adjudicator.remembersEverything(rules);
    }

    void survey(Click c) {
        if (!covers(c)) return;
        long device = Hash64.of(c.device());
        if (pairs.increment(Hash64.mix(device ^ Hash64.of(c.adId()))) == 1) adsOfDevice.increment(device);
    }

    void count(Click c) {
        // Clicks outside the range are judged as well: a copy of a click must be found even when the two copies claim different times.
        Verdict v = adjudicator.judge(c);
        if (!covers(c)) return;
        inRange++;
        if (v == Verdict.VALID && adsOfDevice.get(Hash64.of(c.device())) > adsPerDevice) v = Verdict.DEVICE_FARM;
        long window = PartitionAggregator.windowOf(c.eventTime());
        if (v == Verdict.VALID) valid.compute(new AdMinute(window, c.adId()),
                (_, t) -> new Tally((t == null ? 0 : t.clicks()) + 1, (t == null ? 0 : t.spendMicros()) + c.priceMicros()));
        else rejected.merge(new Rejection(window, c.adId(), v), 1L, Long::sum);
    }

    private boolean covers(Click c) {
        return c.eventTime() >= from && c.eventTime() < to;
    }

    long inRange() {
        return inRange;
    }

    long clicks() {
        return valid.values().stream().mapToLong(Tally::clicks).sum();
    }
}
