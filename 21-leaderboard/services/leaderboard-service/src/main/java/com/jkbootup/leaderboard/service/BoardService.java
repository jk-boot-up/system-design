package com.jkbootup.leaderboard.service;

import com.jkbootup.leaderboard.LeaderboardProperties;
import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.BoardWindows;
import com.jkbootup.leaderboard.core.Neighbourhood;
import com.jkbootup.leaderboard.core.RankSummary;
import com.jkbootup.leaderboard.core.ShardSlice;
import com.jkbootup.leaderboard.core.Standing;
import com.jkbootup.leaderboard.core.TopMerge;
import com.jkbootup.leaderboard.store.BoardUnavailableException;
import com.jkbootup.leaderboard.store.ScoreLedger;
import com.jkbootup.leaderboard.store.ShardStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The read side. Open boards are read from the shards; when a shard is missing, from PostgreSQL, which can do the head of a board just as well but pays for
 * every rank by counting. Closed boards are read from their final standings.
 */
@Service
public class BoardService {
    public enum Mode { AUTO, EXACT, APPROX }
    public enum Source { SHARDS, DATABASE, FINAL }

    public record Row(long rank, Standing standing, String medal) {}
    public record Top(BoardWindow board, List<Row> rows, Source source) {}
    /** @param margin how far the rank may be off, in percent of the rank; 0 when it was counted */
    public record Rank(BoardWindow board, Standing standing, long rank, double margin, long players, Source source) {}
    public record Around(BoardWindow board, Neighbourhood neighbours, Source source) {}

    static final int CACHED = 100;
    private static final int COUNT_MILLIS = 500;

    private record Head(List<Standing> rows, Source source, long takenNanos) {}

    private final ShardStore store;
    private final ScoreLedger ledger;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final LeaderboardProperties props;
    private final MeterRegistry metrics;
    private final Map<String, RankSummary> summaries = new ConcurrentHashMap<>();
    private final Map<String, Head> heads = new ConcurrentHashMap<>();
    private final Map<String, ReentrantLock> refreshing = new ConcurrentHashMap<>();
    /** Counting ranks in PostgreSQL is slow; without a limit, the outage of Redis would become the outage of the database, and scores would be lost. */
    private final Semaphore counting = new Semaphore(4);

    BoardService(ShardStore store, ScoreLedger ledger, TransactionTemplate tx, Clock clock, LeaderboardProperties props, MeterRegistry metrics) {
        this.store = store;
        this.ledger = ledger;
        this.tx = tx;
        this.clock = clock;
        this.props = props;
        this.metrics = metrics;
    }

    public BoardWindow board(String name) {
        return BoardWindows.parse(name, clock.instant())
                .orElseThrow(() -> new ApiException(404, "board-unknown", "Use daily, weekly, season or a full board id such as daily-2026-12-31"));
    }

    private boolean isOver(BoardWindow b) { return !b.end().isAfter(clock.instant()); }

    /** The players counted by the last summary; empty until there is one. */
    public OptionalLong players(BoardWindow b) {
        RankSummary s = summaries.get(b.id());
        return s == null ? OptionalLong.empty() : OptionalLong.of(s.size());
    }

    // ---- the head of the board ----

    public Top top(BoardWindow b, int offset, int limit) {
        if (isOver(b)) return finalTop(b, offset, limit);
        Head h = offset + limit <= CACHED ? cachedHead(b) : readHead(b, offset + limit);
        return new Top(b, rows(h.rows(), offset, limit), h.source());
    }

    /**
     * Everybody looks at the same first page, so each node reads it at most twice a second. One thread refreshes; the others take the old page rather than wait,
     * which keeps a slow shard from piling up requests.
     */
    private Head cachedHead(BoardWindow b) {
        Head h = heads.get(b.id());
        if (h != null && System.nanoTime() - h.takenNanos() < props.topCache().toNanos()) return h;
        ReentrantLock lock = refreshing.computeIfAbsent(b.id(), id -> new ReentrantLock());
        if (h != null && System.nanoTime() - h.takenNanos() < Duration.ofSeconds(5).toNanos()) {
            if (!lock.tryLock()) return h;
        } else {
            lock.lock();
        }
        try {
            Head now = heads.get(b.id());
            if (now != h && now != null) return now;            // somebody refreshed while we waited
            Head fresh = readHead(b, CACHED);
            heads.put(b.id(), fresh);
            return fresh;
        } finally {
            lock.unlock();
        }
    }

    private Head readHead(BoardWindow b, int k) {
        long at = System.nanoTime();
        return orElse(() -> new Head(TopMerge.merge(store.heads(b, k), k), Source.SHARDS, at), () -> new Head(ledger.top(b.id(), k), Source.DATABASE, at));
    }

    private static List<Row> rows(List<Standing> head, int offset, int limit) {
        List<Row> out = new java.util.ArrayList<>();
        for (int i = offset; i < Math.min(head.size(), offset + limit); i++) out.add(new Row(i + 1, head.get(i), null));
        return out;
    }

    private Top finalTop(BoardWindow b, int offset, int limit) {
        if (!ledger.isClosed(b.id())) return new Top(b, rows(ledger.top(b.id(), offset + limit), offset, limit), Source.DATABASE);      // over, in its grace time
        return new Top(b, ledger.finalStandings(b.id(), offset + limit).stream().skip(offset)
                .map(f -> new Row(f.place(), new Standing(f.player(), f.key()), f.medal())).toList(), Source.FINAL);
    }

    // ---- one player ----

    public Rank rank(BoardWindow b, String player, Mode mode) {
        Rank r = isOver(b) ? fromDatabase(b, player, Mode.EXACT) : orElse(() -> fromShards(b, player, mode), () -> fromDatabase(b, player, mode));
        metrics.counter("leaderboard_ranks", "kind", r.margin() == 0 ? "exact" : "estimated", "source", r.source().name().toLowerCase()).increment();
        return r;
    }

    private Rank fromShards(BoardWindow b, String player, Mode mode) {
        Standing me = new Standing(player, store.key(b, player).orElseThrow(() -> notOn(b)));
        RankSummary s = summaries.get(b.id());
        if (estimateIsEnough(s, me, mode)) return estimated(b, me, s, Source.SHARDS);
        long ahead = store.around(b, me, 0).stream().mapToLong(ShardSlice::ahead).sum();
        return new Rank(b, me, ahead + 1, 0, s == null ? 0 : s.size(), Source.SHARDS);
    }

    private Rank fromDatabase(BoardWindow b, String player, Mode mode) {
        Standing me = new Standing(player, ledger.key(b.id(), player).orElseThrow(() -> notOn(b)));
        RankSummary s = summaries.get(b.id());                  // still in memory from before the outage, and still nearly right
        if (estimateIsEnough(s, me, mode)) return estimated(b, me, s, Source.DATABASE);
        return new Rank(b, me, countAhead(b, me) + 1, 0, s == null ? 0 : s.size(), Source.DATABASE);
    }

    private boolean estimateIsEnough(RankSummary s, Standing me, Mode mode) {
        if (mode == Mode.EXACT) return false;
        if (s == null) {
            if (mode == Mode.APPROX) throw new ApiException(503, "no-summary-yet", "There is no summary of this board yet; ask again in a few seconds");
            return false;
        }
        return mode == Mode.APPROX || s.estimateRank(me.key()) > props.exactUpTo();
    }

    private Rank estimated(BoardWindow b, Standing me, RankSummary s, Source source) {
        return new Rank(b, me, s.estimateRank(me.key()), props.epsilon() / 2 * 100, s.size(), source);
    }

    public Around around(BoardWindow b, String player, int radius) {
        if (isOver(b)) return aroundInDatabase(b, player, radius);
        return orElse(() -> {
            Standing me = new Standing(player, store.key(b, player).orElseThrow(() -> notOn(b)));
            return new Around(b, Neighbourhood.of(me, store.around(b, me, radius), radius), Source.SHARDS);
        }, () -> aroundInDatabase(b, player, radius));
    }

    private Around aroundInDatabase(BoardWindow b, String player, int radius) {
        Standing me = new Standing(player, ledger.key(b.id(), player).orElseThrow(() -> notOn(b)));
        return new Around(b, Neighbourhood.of(me, List.of(ledger.around(b.id(), me, radius, countAhead(b, me))), radius), Source.DATABASE);
    }

    private long countAhead(BoardWindow b, Standing me) {
        if (!counting.tryAcquire()) throw busy();
        try {
            return tx.execute(t -> {
                ledger.limitStatementTime(COUNT_MILLIS);
                return ledger.countAhead(b.id(), me);
            });
        } catch (DataAccessException e) {
            throw busy();
        } finally {
            counting.release();
        }
    }

    private <T> T orElse(Supplier<T> shards, Supplier<T> database) {
        try {
            return shards.get();
        } catch (BoardUnavailableException e) {
            metrics.counter("leaderboard_fallback_reads").increment();
            return database.get();
        }
    }

    private static ApiException busy() { return new ApiException(503, "rank-unavailable", "Exact ranks are not available right now; try again shortly or ask for rank=approx"); }

    private static ApiException notOn(BoardWindow b) { return new ApiException(404, "player-not-ranked", "The player has no score on " + b.id()); }

    // ---- summaries ----

    @Scheduled(fixedDelayString = "${leaderboard.summary-interval}")
    public void summarise() {
        List<BoardWindow> open = BoardWindows.at(clock.instant());
        List<String> ids = open.stream().map(BoardWindow::id).toList();
        summaries.keySet().retainAll(ids);
        heads.keySet().retainAll(ids);
        for (BoardWindow b : open) {
            try {
                summaries.put(b.id(), metrics.timer("leaderboard_summary").record(() -> new RankSummary(store.samples(b, props.epsilon()), clock.instant())));
            } catch (BoardUnavailableException e) {
                return;                                         // keep the old ones
            }
        }
    }
}
