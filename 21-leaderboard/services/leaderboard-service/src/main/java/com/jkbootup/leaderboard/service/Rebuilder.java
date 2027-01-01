package com.jkbootup.leaderboard.service;

import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.BoardWindows;
import com.jkbootup.leaderboard.core.ShardRouter;
import com.jkbootup.leaderboard.core.Standing;
import com.jkbootup.leaderboard.store.BoardUnavailableException;
import com.jkbootup.leaderboard.store.ScoreLedger;
import com.jkbootup.leaderboard.store.ShardStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fills shards that have lost their data. New scores keep flowing into the shard meanwhile; both sides only ever raise a player, so it does not matter
 * who comes first. One pass over each open board serves all cold shards together.
 */
@Component
public class Rebuilder {
    private static final Logger LOG = LoggerFactory.getLogger(Rebuilder.class);
    private static final long LOCK = 0x6c656164_6572L;          // any number that nothing else in this database uses
    private static final int CHUNK = 500;                       // small enough that Redis is never busy with one script for long

    private final ScoreLedger ledger;
    private final ShardStore store;
    private final ShardRouter router;
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final AtomicInteger cold;

    Rebuilder(ScoreLedger ledger, ShardStore store, ShardRouter router, JdbcClient db, PlatformTransactionManager transactions, Clock clock, MeterRegistry metrics) {
        this.ledger = ledger;
        this.store = store;
        this.router = router;
        this.db = db;
        this.tx = new TransactionTemplate(transactions);
        this.tx.setTimeout(300);                                // a big board takes longer than the five seconds a request may have
        this.tx.setReadOnly(true);
        this.clock = clock;
        this.metrics = metrics;
        this.cold = metrics.gauge("leaderboard_cold_shards", new AtomicInteger());
    }

    @Scheduled(fixedDelay = 1000)
    void work() { fillColdShards(); }

    /** @return how many players were written to shards */
    public long fillColdShards() {
        try {
            Set<Integer> need = coldShards();
            measure(need);
            if (need.isEmpty()) return 0;
            long rows = tx.execute(t -> {
                // One node fills, the others go on answering. The lock goes away with the transaction, also when the node dies.
                if (!db.sql("SELECT pg_try_advisory_xact_lock(?)").param(LOCK).query(Boolean.class).single()) return 0L;
                return fill(coldShards());
            });
            measure(coldShards());                              // now, not in the next round: an alert should end when the trouble ends
            return rows;
        } catch (BoardUnavailableException e) {
            LOG.info("filling stopped, will start again: {}", e.getMessage());
            return 0;
        }
    }

    private void measure(Set<Integer> need) { cold.set(need.size() + store.shards() - store.reachable().size()); }

    private Set<Integer> coldShards() {
        Set<Integer> out = new TreeSet<>();
        for (int s : store.reachable()) if (!store.isWarm(s)) out.add(s);
        return out;
    }

    private long fill(Set<Integer> shards) {
        if (shards.isEmpty()) return 0;
        long began = System.nanoTime();
        Map<Integer, String> tokens = new HashMap<>();
        for (int s : shards) tokens.put(s, store.beginLoading(s));

        Map<Integer, List<String>> bans = new HashMap<>();
        for (String p : ledger.banned()) bans.computeIfAbsent(router.shardOf(p), k -> new ArrayList<>()).add(p);
        for (int s : shards) store.loadBans(s, bans.getOrDefault(s, List.of()));        // before the scores, so none of them slips in

        long[] rows = {0};
        for (BoardWindow board : BoardWindows.at(clock.instant())) {
            Map<Integer, List<Standing>> chunks = new HashMap<>();
            for (int s : shards) chunks.put(s, new ArrayList<>(CHUNK));
            ledger.scan(board.id(), row -> {
                int s = router.shardOf(row.player());
                List<Standing> chunk = chunks.get(s);
                if (chunk == null) return;                      // a shard that is fine
                chunk.add(row);
                rows[0]++;
                if (chunk.size() == CHUNK) {
                    store.load(s, board, chunk);
                    chunk.clear();
                }
            });
            chunks.forEach((s, chunk) -> store.load(s, board, chunk));
        }
        for (int s : shards)
            if (!store.finishLoading(s, tokens.get(s))) LOG.warn("shard {} lost its data while it was being filled; again", s);
        long took = System.nanoTime() - began;
        metrics.timer("leaderboard_rebuild").record(took, TimeUnit.NANOSECONDS);
        LOG.info("filled shards {} with {} entries in {} ms", shards, rows[0], took / 1_000_000);
        return rows[0];
    }
}
