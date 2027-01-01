package com.jkbootup.adclicks.aggregator.core;

import com.jkbootup.adclicks.aggregator.core.SplitTable.AdSplit;
import com.jkbootup.adclicks.aggregator.core.SplitTable.Version;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides which ads are split. Only the owner of an ad's home partition decides, so there is one decision maker for each ad and no need to
 * agree with anybody. For a split ad the home partition sees about 1/splits of the clicks, so its rate is multiplied back.
 */
public final class SplitPlanner {
    /** Panes in a row an ad must be calm before it is put together again; without this an ad near the limit would switch back and forth. */
    static final int CALM_PANES = 6;

    private final double clicksPerPartition;
    private final int partitions;
    private final long leadMs, keepMs;
    private final Map<String, Integer> calm = new HashMap<>();

    /**
     * @param clicksPerPartition clicks per second of one ad that one partition should carry at most
     * @param leadMs             how long before it starts a decision is published, so that every collector has it in time
     * @param keepMs             how long an old version is kept: as long as an impression from its time can still be clicked and repeated
     */
    public SplitPlanner(double clicksPerPartition, int partitions, long leadMs, long keepMs) {
        this.clicksPerPartition = clicksPerPartition;
        this.partitions = partitions;
        this.leadMs = leadMs;
        this.keepMs = keepMs;
    }

    /** @return the ads whose number of splits changes, with their new history */
    public List<AdSplit> plan(int partition, List<HotAds.Load> loads, SplitTable table, long now) {
        Map<String, Double> rates = new HashMap<>();
        for (HotAds.Load l : loads) if (Routing.home(l.adId(), partitions) == partition) rates.put(l.adId(), l.clicksPerSecond());
        // A split ad that is not even among the candidates any more has cooled down.
        for (AdSplit s : table.all()) if (s.newest() > 1 && Routing.home(s.adId(), partitions) == partition) rates.putIfAbsent(s.adId(), 0.0);

        List<AdSplit> changes = new ArrayList<>();
        rates.forEach((ad, seen) -> {
            AdSplit current = table.get(ad);
            int splits = current.newest(), wanted = splitsFor(seen * splits);
            if (wanted > splits) {
                calm.remove(ad);
                changes.add(changed(current, wanted, now));
            } else if (wanted * 2 < splits || (wanted == 1 && splits > 1 && seen * splits < clicksPerPartition / 2)) {
                if (calm.merge(ad, 1, Integer::sum) >= CALM_PANES) {
                    calm.remove(ad);
                    changes.add(changed(current, wanted, now));
                }
            } else {
                calm.remove(ad);
            }
        });
        return changes;
    }

    /** Powers of two, so that a growing ad changes its routing only a few times. */
    private int splitsFor(double clicksPerSecond) {
        int splits = 1;
        while (splits < partitions && clicksPerSecond > clicksPerPartition * splits) splits *= 2;
        return Math.min(splits, partitions);
    }

    private AdSplit changed(AdSplit current, int splits, long now) {
        List<Version> versions = new ArrayList<>(current.versions());
        versions.add(new Version(now + leadMs, splits));
        // Of the versions that began before the oldest usable impression only the newest still matters.
        while (versions.size() > 1 && versions.get(1).from() <= now - keepMs) versions.removeFirst();
        return new AdSplit(current.adId(), versions);
    }
}
