package com.jkbootup.adclicks.aggregator.replay;

import com.jkbootup.adclicks.aggregator.Settings;
import com.jkbootup.adclicks.aggregator.core.PartitionAggregator;
import com.jkbootup.adclicks.aggregator.store.CheckpointStore;
import com.jkbootup.adclicks.aggregator.store.ReplayStore;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalLong;
import javax.sql.DataSource;

/**
 * {@code replay --from 2026-01-31T10:00:00Z --to 2026-01-31T11:00:00Z --reason "daily correction"}, or {@code --last-minutes 60} for the newest
 * minutes that are closed. A result that differs from the numbers in force by more than {@code --max-change} (default 0.2) is kept but not
 * published: that much change is more often a mistake in the rules than in the counts. {@code --force} publishes it all the same.
 */
public final class ReplayCommand {
    static final int DONE = 0, WRONG_USE = 2, HELD = 3;
    private static final long WAIT_FOR_LATE_MS = 24 * 3600_000L;

    private ReplayCommand() {}

    public static int run(Settings s, DataSource db, String[] args) throws SQLException {
        Map<String, String> o = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--force")) o.put("--force", "yes");
            else if (args[i].startsWith("--") && i + 1 < args.length) o.put(args[i], args[++i]);
            else return refuse("not understood: " + args[i]);
        }
        OptionalLong complete = new CheckpointStore(db).finalUpTo(s.partitions());
        if (complete.isEmpty()) return refuse("not every partition has been read yet, so no minute is closed");
        long closed = PartitionAggregator.windowOf(complete.getAsLong()), from, to;
        try {
            if (o.containsKey("--last-minutes")) {
                to = closed;
                from = to - Integer.parseInt(o.get("--last-minutes")) * 60_000L;
            } else {
                from = Instant.parse(o.getOrDefault("--from", "")).toEpochMilli();
                to = Instant.parse(o.getOrDefault("--to", "")).toEpochMilli();
            }
        } catch (RuntimeException e) {
            return refuse("give --last-minutes N, or --from and --to as 2026-01-31T10:00:00Z");
        }
        if (from % 60_000 != 0 || to % 60_000 != 0 || from >= to) return refuse("the range must be whole minutes and not empty");
        // Publishing a minute that is still open would hide the clicks that the stream counts after the replay has read the log.
        if (to > closed) return refuse("minutes are closed only up to " + Instant.ofEpochMilli(closed));

        try (ReplayStore store = new ReplayStore(db)) {
            long run = store.begin(from, to, o.getOrDefault("--reason", "manual"));
            try {
                Recount recount = new Recount(from, to, s.rules(), Integer.parseInt(o.getOrDefault("--ads-per-device", "50")));
                long start = System.nanoTime(), read;
                try (RawLog log = new RawLog(s, from, to + WAIT_FOR_LATE_MS)) {
                    log.forEach(recount::survey);
                    read = log.forEach(recount::count);
                }
                store.write(run, recount.valid, recount.rejected);
                long before = store.clicksInForce(from, to), after = recount.clicks();
                double change = before == 0 ? (after == 0 ? 0 : 1) : Math.abs(after - before) / (double) before;
                System.out.printf("run %d: %s to %s%n", run, Instant.ofEpochMilli(from), Instant.ofEpochMilli(to));
                System.out.printf("  %,d raw records read twice in %.1f s, %,d in the range%n", read, (System.nanoTime() - start) / 1e9, recount.inRange());
                System.out.printf("  billed clicks %,d -> %,d (%.2f %%)%n", before, after, change * 100);
                for (String line : store.largestChanges(run, from, to, 10)) System.out.println("    " + line);
                if (change > Double.parseDouble(o.getOrDefault("--max-change", "0.2")) && !o.containsKey("--force")) {
                    store.hold(run, recount.inRange(), before, after);
                    System.out.println("  HELD: the change is larger than allowed; look at it, then run again with --force");
                    return HELD;
                }
                store.publish(run, from, to, recount.inRange(), before, after);
                System.out.println("  PUBLISHED: readers use this run from now on");
                return DONE;
            } catch (SQLException | RuntimeException e) {
                try {
                    store.fail(run);
                } catch (SQLException again) {
                    e.addSuppressed(again);
                }
                throw e;
            }
        }
    }

    private static int refuse(String why) {
        System.err.println("refused: " + why);
        return WRONG_USE;
    }
}
