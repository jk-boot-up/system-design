package com.jkbootup.leaderboard.service;

import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.BoardWindows;
import com.jkbootup.leaderboard.store.BoardUnavailableException;
import com.jkbootup.leaderboard.store.ScoreLedger;
import com.jkbootup.leaderboard.store.ScoreLedger.Outgoing;
import com.jkbootup.leaderboard.store.ShardStore;
import com.jkbootup.leaderboard.store.ShardStore.Entry;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Brings every change from the outbox to the shards, at least once. Most were already delivered by the request itself; doing it again changes nothing,
 * because raising to a maximum and banning can both be repeated in any order. That is why no sequence numbers are needed and all nodes may work at once.
 */
@Component
public class Projector {
    static final int BATCH = 500;
    private final ScoreLedger ledger;
    private final ShardStore store;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final AtomicLong waiting;

    Projector(ScoreLedger ledger, ShardStore store, TransactionTemplate tx, Clock clock, MeterRegistry metrics) {
        this.ledger = ledger;
        this.store = store;
        this.tx = tx;
        this.clock = clock;
        this.waiting = metrics.gauge("leaderboard_outbox_waiting", new AtomicLong());
    }

    @Scheduled(fixedDelay = 200)
    void work() {
        while (deliverBatch() == BATCH) { /* more is waiting */ }
    }

    @Scheduled(fixedDelay = 5000)
    void measure() { waiting.set(ledger.outgoing()); }

    /** Apply first, delete after. A crash in between repeats the batch, the other way round would lose it. */
    public int deliverBatch() {
        Set<Integer> reachable = store.reachable();
        if (reachable.isEmpty()) return 0;
        return tx.execute(t -> {
            List<Outgoing> batch = ledger.takeOutgoing(reachable, BATCH);
            List<Long> done = new ArrayList<>();
            for (Outgoing o : batch) {
                try {
                    apply(o);
                    done.add(o.id());
                } catch (BoardUnavailableException e) {
                    break;                                  // it went away meanwhile; keep what is not delivered
                }
            }
            if (!done.isEmpty()) ledger.deleteOutgoing(done);
            return done.size();
        });
    }

    private void apply(Outgoing o) {
        Instant now = clock.instant();
        List<BoardWindow> boards = BoardWindows.at(o.achievedAt()).stream().filter(b -> b.end().isAfter(now)).toList();
        if (o.kind().equals("BAN")) store.ban(o.player(), BoardWindows.at(now));
        else store.raise(o.player(), boards.stream().map(b -> new Entry(b, b.keyFor(o.score(), o.achievedAt()))).toList());
    }
}
