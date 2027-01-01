package com.jkbootup.leaderboard.service;

import com.jkbootup.leaderboard.LeaderboardProperties;
import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.BoardWindows;
import com.jkbootup.leaderboard.core.ScoreRule;
import com.jkbootup.leaderboard.core.ShardRouter;
import com.jkbootup.leaderboard.core.SignedTokens;
import com.jkbootup.leaderboard.store.ScoreLedger;
import com.jkbootup.leaderboard.store.ScoreLedger.Submission;
import com.jkbootup.leaderboard.store.ShardStore;
import com.jkbootup.leaderboard.store.ShardStore.Entry;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The write side: hand out runs, take scores, review doubtful ones, ban.
 *
 * <p>Every change is one PostgreSQL transaction that also leaves a note in the outbox. Only after the commit does this class try to bring it to the shards,
 * so that the player sees it at once. If that fails, or the process dies right there, the note is still in the outbox and {@link Projector} delivers it.
 */
@Service
public class ScoreService {
    private static final Logger LOG = LoggerFactory.getLogger(ScoreService.class);

    public record Run(UUID runId, String token, Instant startedAt, Instant expiresAt) {}
    /** @param replayed the same run was handed in before; nothing was changed now */
    public record Outcome(Submission submission, List<String> improved, boolean replayed) {}

    private final ScoreLedger ledger;
    private final ShardStore store;
    private final ShardRouter router;
    private final SignedTokens tokens;
    private final ScoreRule rule;
    private final TransactionTemplate tx;
    private final LeaderboardProperties props;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final Set<String> knownBoards = ConcurrentHashMap.newKeySet();

    ScoreService(ScoreLedger ledger, ShardStore store, ShardRouter router, SignedTokens tokens, ScoreRule rule, TransactionTemplate tx, LeaderboardProperties props,
                 Clock clock, MeterRegistry metrics) {
        this.ledger = ledger;
        this.store = store;
        this.router = router;
        this.tokens = tokens;
        this.rule = rule;
        this.tx = tx;
        this.props = props;
        this.clock = clock;
        this.metrics = metrics;
    }

    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MILLIS); }

    /** A new run replaces the one before it. So nobody can open a hundred runs, wait an hour and hand in a hundred long games. */
    public Run startRun(String player) {
        Instant now = now();
        UUID run = UUID.randomUUID();
        if (!ledger.startRun(player, run, now)) throw banned();
        return new Run(run, tokens.issue("run", run + "|" + now.toEpochMilli() + "|" + player, props.runTtl()), now, now.plus(props.runTtl()));
    }

    public Outcome submit(String player, String runToken, long score) {
        String[] run = tokens.open("run", runToken).map(c -> c.split("\\|", 3))
                .orElseThrow(() -> new ApiException(422, "run-invalid", "The run ticket is not genuine or has expired"));
        if (!run[2].equals(player)) throw new ApiException(403, "run-of-somebody-else", "This run was handed out to another player");
        UUID runId = UUID.fromString(run[0]);
        Instant startedAt = Instant.ofEpochMilli(Long.parseLong(run[1]));
        BoardWindows.at(now()).forEach(this::ensureBoard);
        BoardWindows.at(now().plusSeconds(10)).forEach(this::ensureBoard);      // the transaction below may begin before midnight and read the clock after it

        Outcome out = tx.execute(t -> {
            ScoreLedger.Player p = ledger.lockPlayer(player).orElseThrow(() -> new ApiException(422, "run-invalid", "Unknown player"));
            Optional<Submission> before = ledger.submission(runId);      // read under the lock: a retry waits for the original, then finds it
            if (before.isPresent()) {
                if (before.get().score() != score) throw new ApiException(409, "run-already-used", "This run was handed in with another score");
                return new Outcome(before.get(), List.of(), true);
            }
            if (p.banned()) throw banned();
            if (!runId.equals(p.currentRun())) throw new ApiException(409, "run-superseded", "A newer run was started after this one");
            Instant at = now();                                          // our clock, never the client's
            Optional<String> objection = rule.objection(score, Duration.between(startedAt, at));
            Submission s = new Submission(runId, player, score, startedAt, at, objection.isPresent() ? "QUARANTINED" : "RANKED", objection.orElse(null));
            ledger.insert(s);
            return new Outcome(s, objection.isPresent() ? List.of() : record(player, score, at, BoardWindows.at(at)), false);
        });
        metrics.counter("leaderboard_submissions", "outcome", out.replayed() ? "replayed" : out.submission().status().toLowerCase()).increment();
        if (!out.improved().isEmpty()) deliverNow(player, score, out.submission().acceptedAt());
        return out;
    }

    /** Inside a transaction: the best per board, and the note for the shards if anything changed. */
    private List<String> record(String player, long score, Instant at, List<BoardWindow> boards) {
        List<String> improved = new ArrayList<>();
        for (BoardWindow b : boards) if (ledger.raise(b, player, b.keyFor(score, at))) improved.add(b.id());
        if (!improved.isEmpty()) ledger.enqueue(router.shardOf(player), "SCORE", player, score, at, now());
        return improved;
    }

    private void ensureBoard(BoardWindow b) {
        if (knownBoards.contains(b.id())) return;
        ledger.ensureBoard(b);
        knownBoards.add(b.id());
    }

    private void deliverNow(String player, long score, Instant at) {
        try {
            store.raise(player, entries(score, at));
        } catch (RuntimeException e) {
            metrics.counter("leaderboard_direct_delivery_failures").increment();
            LOG.debug("not delivered at once, the outbox will: {}", e.getMessage());
        }
    }

    static List<Entry> entries(long score, Instant at) {
        return BoardWindows.at(at).stream().map(b -> new Entry(b, b.keyFor(score, at))).toList();
    }

    // ---- moderation ----

    public List<Submission> waitingForReview() { return ledger.waitingForReview(100); }

    /** An approved score counts from the moment it was reached, on those of its boards that are still open. */
    public Outcome review(UUID runId, boolean approve) {
        Outcome out = tx.execute(t -> {
            Submission s = ledger.lockSubmission(runId).orElseThrow(() -> new ApiException(404, "run-unknown", "No such run was handed in"));
            String wanted = approve ? "RANKED" : "REJECTED";
            if (s.status().equals(wanted)) return new Outcome(s, List.of(), true);
            if (!s.status().equals("QUARANTINED")) throw new ApiException(409, "already-reviewed", "The run is " + s.status());
            if (approve && ledger.lockPlayer(s.player()).orElseThrow().banned()) throw new ApiException(409, "player-banned", "The player is banned");
            ledger.setStatus(runId, wanted);
            List<String> improved = List.of();
            if (approve) {
                List<BoardWindow> boards = BoardWindows.at(s.acceptedAt());
                Set<String> open = ledger.lockOpen(boards);
                improved = record(s.player(), s.score(), s.acceptedAt(), boards.stream().filter(b -> open.contains(b.id())).toList());
            }
            return new Outcome(new Submission(runId, s.player(), s.score(), s.startedAt(), s.acceptedAt(), wanted, s.reason()), improved, false);
        });
        if (!out.improved().isEmpty()) deliverNow(out.submission().player(), out.submission().score(), out.submission().acceptedAt());
        return out;
    }

    /** @return from how many open boards the player was removed */
    public int ban(String player) {
        Instant now = now();
        int removed = tx.execute(t -> {
            if (!ledger.ban(player, now)) throw new ApiException(404, "player-unknown", "No such player");
            ledger.enqueue(router.shardOf(player), "BAN", player, 0, now, now);
            return ledger.removeFromOpenBoards(player);
        });
        try {
            store.ban(player, BoardWindows.at(now));
        } catch (RuntimeException e) {
            LOG.warn("ban of {} not delivered at once, the outbox will: {}", player, e.getMessage());
        }
        return removed;
    }

    private static ApiException banned() { return new ApiException(403, "player-banned", "This player may not take part"); }
}
