package com.jkbootup.leaderboard.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.RankKey;
import com.jkbootup.leaderboard.core.Standing;
import com.jkbootup.leaderboard.service.BoardService.Around;
import com.jkbootup.leaderboard.service.BoardService.Rank;
import com.jkbootup.leaderboard.service.BoardService.Top;
import com.jkbootup.leaderboard.service.ScoreService.Outcome;
import com.jkbootup.leaderboard.store.ScoreLedger.Submission;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** What goes over the wire. */
final class Views {
    private Views() {}

    record BoardView(String id, String kind, Instant start, Instant end, @JsonInclude(JsonInclude.Include.NON_NULL) Long players) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RowView(long rank, String player, long score, Instant reachedAt, String medal) {
        static RowView of(BoardWindow b, long rank, Standing s, String medal) {
            return new RowView(rank, s.player(), RankKey.score(s.key()), b.reachedAt(s.key()), medal);
        }
    }

    record TopView(String board, String source, List<RowView> rows) {
        static TopView of(Top t) {
            return new TopView(t.board().id(), t.source().name().toLowerCase(), t.rows().stream().map(r -> RowView.of(t.board(), r.rank(), r.standing(), r.medal())).toList());
        }
    }

    /** @param marginPercent the true rank is within this many percent of {@code rank} at the time of the last summary; 0 means it was counted */
    record RankView(String board, String source, String player, long rank, boolean exact, double marginPercent, long score, Instant reachedAt, long players) {
        static RankView of(Rank r) {
            return new RankView(r.board().id(), r.source().name().toLowerCase(), r.standing().player(), r.rank(), r.margin() == 0, r.margin(),
                    RankKey.score(r.standing().key()), r.board().reachedAt(r.standing().key()), r.players());
        }
    }

    record NeighboursView(String board, String source, long rank, List<RowView> rows) {
        static NeighboursView of(Around a) {
            List<RowView> rows = new ArrayList<>();
            var n = a.neighbours();
            long rank = n.rank() - n.above().size();
            for (Standing s : n.above()) rows.add(RowView.of(a.board(), rank++, s, null));
            rows.add(RowView.of(a.board(), rank++, n.self(), null));
            for (Standing s : n.below()) rows.add(RowView.of(a.board(), rank++, s, null));
            return new NeighboursView(a.board().id(), a.source().name().toLowerCase(), n.rank(), rows);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SubmissionView(UUID runId, String player, long score, Instant acceptedAt, String status, String reason, List<String> improvedBoards) {
        static SubmissionView of(Submission s, List<String> improved) {
            return new SubmissionView(s.runId(), s.player(), s.score(), s.acceptedAt(), s.status(), s.reason(), improved);
        }
        static SubmissionView of(Outcome o) { return of(o.submission(), o.improved()); }
    }
}
