package com.jkbootup.adclicks.aggregator.core;

import com.jkbootup.adclicks.aggregator.core.Checkpoint.AdMinute;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.Poison;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.Rejection;
import com.jkbootup.adclicks.aggregator.core.Checkpoint.Tally;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns the clicks of one partition into counts per ad and minute of event time. One thread owns it, so it needs no locks.
 *
 * <p>Two kinds of state are kept apart on purpose:
 * <ul>
 *   <li><b>Counts</b> live in the database. Only the difference since the last checkpoint is in memory.</li>
 *   <li><b>Memory of the rules</b> (ids seen, counts per device) is never saved. It is rebuilt from the raw log: after a restart the last
 *       minutes before the checkpoint are read again with {@code offset < nextOffset}, which feeds the rules but counts nothing.</li>
 * </ul>
 */
public final class PartitionAggregator {
    public static final long WINDOW_MS = 60_000;
    public static final long NO_TIME = Long.MIN_VALUE;

    private final int partition;
    private final long epoch;
    private final long watermarkDelayMs;
    private final Adjudicator adjudicator;
    private final HotAds hotAds;

    private long savedOffset, nextOffset, watermark, maxReceivedAt;
    private Map<AdMinute, Tally> valid = new HashMap<>();
    private Map<Rejection, Long> rejected = new HashMap<>();
    private List<Poison> poison = new ArrayList<>();

    /** @param watermark the saved watermark, or {@link #NO_TIME} for a partition that was never read */
    public PartitionAggregator(int partition, long epoch, long nextOffset, long watermark, long maxReceivedAt, Rules rules, long watermarkDelayMs,
                               HotAds hotAds) {
        this.partition = partition;
        this.epoch = epoch;
        this.savedOffset = this.nextOffset = nextOffset;
        this.watermark = watermark;
        this.maxReceivedAt = maxReceivedAt;
        this.watermarkDelayMs = watermarkDelayMs;
        this.adjudicator = new Adjudicator(rules.checkedFor(watermarkDelayMs));
        this.hotAds = hotAds;
    }

    /** @return the verdict, or null for a record that was counted before and is only read again to rebuild the memory of the rules */
    public Verdict accept(long offset, Click c) {
        Verdict verdict = adjudicator.judge(c);
        hotAds.add(c.adId(), c.receivedAt());
        if (offset < nextOffset) return null;
        nextOffset = offset + 1;
        maxReceivedAt = Math.max(maxReceivedAt, c.receivedAt());

        long eventTime = c.eventTime(), window = windowOf(eventTime);
        // The window is closed when the watermark reached its end. Late is decided last: a bad click is bad, late or not.
        if (verdict == Verdict.VALID && watermark >= window + WINDOW_MS) verdict = Verdict.LATE;
        if (verdict == Verdict.VALID) {
            valid.compute(new AdMinute(window, c.adId()), (_, t) -> (t == null ? new Tally(0, 0) : t).plus(c.priceMicros()));
        } else {
            rejected.merge(new Rejection(window, c.adId(), verdict), 1L, Long::sum);
        }
        advanceTo(eventTime - watermarkDelayMs);
        return verdict;
    }

    /** A record that is not a click. It takes its place in the log like any other. */
    public void acceptPoison(long offset, String error, byte[] payload) {
        if (offset < nextOffset) return;
        nextOffset = offset + 1;
        poison.add(new Poison(offset, error, payload));
    }

    /**
     * The caller has made sure that this partition is read to its end and that nothing has arrived for {@code quietMs}. Without this, one
     * partition with no traffic would keep all windows of all partitions open for ever.
     */
    public void idle(long now, long quietMs) {
        advanceTo(now - quietMs - watermarkDelayMs);
    }

    /** A watermark never goes back: a window that was said to be final stays final. */
    private void advanceTo(long time) {
        watermark = Math.max(watermark, time);
    }

    /** Takes the counts since the last call. The caller must save them before it asks again; it repeats the same object until that works. */
    public Checkpoint drain() {
        Checkpoint c = new Checkpoint(partition, epoch, savedOffset, nextOffset, watermark, maxReceivedAt, valid, rejected, poison);
        savedOffset = nextOffset;
        valid = new HashMap<>();
        rejected = new HashMap<>();
        poison = new ArrayList<>();
        return c;
    }

    public static long windowOf(long eventTime) {
        return Math.floorDiv(eventTime, WINDOW_MS) * WINDOW_MS;
    }

    public long watermark() {
        return watermark;
    }

    public long nextOffset() {
        return nextOffset;
    }

    public int pendingRows() {
        return valid.size() + rejected.size() + poison.size();
    }

    public long rememberedIds() {
        return adjudicator.remembered();
    }

    public HotAds hotAds() {
        return hotAds;
    }
}
