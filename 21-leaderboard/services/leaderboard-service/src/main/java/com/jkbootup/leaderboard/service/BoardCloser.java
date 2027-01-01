package com.jkbootup.leaderboard.service;

import com.jkbootup.leaderboard.LeaderboardProperties;
import com.jkbootup.leaderboard.store.ScoreLedger;
import java.time.Clock;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes the final standings of boards that are over, exactly once. Places, medals and the mark "closed" are one transaction: a crash leaves either nothing or
 * everything. It counts in PostgreSQL and not in Redis, because medals are not given out from a copy.
 */
@Component
public class BoardCloser {
    private static final Logger LOG = LoggerFactory.getLogger(BoardCloser.class);
    private final ScoreLedger ledger;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final LeaderboardProperties props;

    BoardCloser(ScoreLedger ledger, TransactionTemplate tx, Clock clock, LeaderboardProperties props) {
        this.ledger = ledger;
        this.tx = tx;
        this.clock = clock;
        this.props = props;
    }

    @Scheduled(fixedDelay = 10_000)
    void work() {
        while (closeOne().isPresent()) { /* the next one */ }
    }

    /** @return the board that was closed, if any was due and no other node had it */
    public Optional<String> closeOne() {
        return tx.execute(t -> {
            Optional<String> board = ledger.lockClosable(clock.instant().minus(props.closingGrace()));
            board.ifPresent(id -> {
                int places = ledger.archive(id, props.keepPlaces());
                ledger.markClosed(id, clock.instant());
                LOG.info("closed {} with {} places", id, places);
            });
            return board;
        });
    }
}
