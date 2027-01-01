package com.jkbootup.leaderboard.store;

import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.ShardSlice;
import com.jkbootup.leaderboard.core.Standing;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** All SQL of the service. Transactions are opened by the callers, who know what belongs together. */
@Repository
public class ScoreLedger {
    public record Player(UUID currentRun, boolean banned) {}
    public record Submission(UUID runId, String player, long score, Instant startedAt, Instant acceptedAt, String status, String reason) {}
    public record Outgoing(long id, int shard, String kind, String player, long score, Instant achievedAt) {}
    public record FinalStanding(int place, String player, long key, String medal) {}

    private static final RowMapper<Standing> STANDING = (r, n) -> new Standing(r.getString("player_id"), r.getLong("sort_key"));
    private static final RowMapper<Submission> SUBMISSION = (r, n) -> new Submission(r.getObject("run_id", UUID.class), r.getString("player_id"), r.getLong("score"),
            r.getTimestamp("started_at").toInstant(), r.getTimestamp("accepted_at").toInstant(), r.getString("status"), r.getString("reason"));

    private final JdbcClient db;
    private final JdbcTemplate template;

    ScoreLedger(JdbcClient db, JdbcTemplate template) {
        this.db = db;
        this.template = template;
    }

    // ---- players and runs ----

    /** @return false when the player is banned */
    public boolean startRun(String player, UUID run, Instant now) {
        return db.sql("""
                INSERT INTO player (id, current_run, created_at) VALUES (?, ?, ?)
                ON CONFLICT (id) DO UPDATE SET current_run = excluded.current_run WHERE player.banned_at IS NULL""")
                .params(player, run, Timestamp.from(now)).update() == 1;
    }

    /** Locks the player's row, so two requests of the same player wait for each other and everybody else passes. */
    public Optional<Player> lockPlayer(String player) {
        return db.sql("SELECT current_run, banned_at IS NOT NULL AS banned FROM player WHERE id = ? FOR UPDATE").param(player)
                .query((r, n) -> new Player(r.getObject("current_run", UUID.class), r.getBoolean("banned"))).optional();
    }

    public Optional<Submission> submission(UUID run) {
        return db.sql("SELECT * FROM submission WHERE run_id = ?").param(run).query(SUBMISSION).optional();
    }

    public Optional<Submission> lockSubmission(UUID run) {
        return db.sql("SELECT * FROM submission WHERE run_id = ? FOR UPDATE").param(run).query(SUBMISSION).optional();
    }

    public void insert(Submission s) {
        db.sql("INSERT INTO submission (run_id, player_id, score, started_at, accepted_at, status, reason) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(s.runId(), s.player(), s.score(), Timestamp.from(s.startedAt()), Timestamp.from(s.acceptedAt()), s.status(), s.reason()).update();
    }

    public void setStatus(UUID run, String status) { db.sql("UPDATE submission SET status = ? WHERE run_id = ?").params(status, run).update(); }

    public List<Submission> waitingForReview(int limit) {
        return db.sql("SELECT * FROM submission WHERE status = 'QUARANTINED' ORDER BY accepted_at LIMIT ?").param(limit).query(SUBMISSION).list();
    }

    // ---- boards ----

    public void ensureBoard(BoardWindow b) {
        db.sql("INSERT INTO board (id, kind, starts_at, ends_at) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING")
                .params(b.id(), b.kind().name(), Timestamp.from(b.start()), Timestamp.from(b.end())).update();
    }

    /** Raises the player's best. A worse result changes no row and writes nothing to the index. @return whether it was an improvement */
    public boolean raise(BoardWindow b, String player, long key) {
        return db.sql("""
                INSERT INTO board_best (board_id, player_id, sort_key) VALUES (?, ?, ?)
                ON CONFLICT (board_id, player_id) DO UPDATE SET sort_key = excluded.sort_key WHERE excluded.sort_key > board_best.sort_key""")
                .params(b.id(), player, key).update() == 1;
    }

    /** The boards of the list that are not closed; they stay open until this transaction ends. */
    public Set<String> lockOpen(List<BoardWindow> boards) {
        return new HashSet<>(db.sql("SELECT id FROM board WHERE id IN (:ids) AND closed_at IS NULL FOR SHARE")
                .param("ids", boards.stream().map(BoardWindow::id).toList()).query(String.class).list());
    }

    public OptionalLong key(String board, String player) {
        return db.sql("SELECT sort_key FROM board_best WHERE board_id = ? AND player_id = ?").params(board, player).query(Long.class).optional()
                .map(OptionalLong::of).orElse(OptionalLong.empty());
    }

    public List<Standing> top(String board, int limit) {
        return db.sql("SELECT player_id, sort_key FROM board_best WHERE board_id = ? ORDER BY sort_key DESC, player_id DESC LIMIT ?")
                .params(board, limit).query(STANDING).list();
    }

    /** The rank by counting. Exact, and the work grows with the rank: the reason why there is a second store at all. */
    public long countAhead(String board, Standing s) {
        return db.sql("SELECT count(*) FROM board_best WHERE board_id = ? AND (sort_key, player_id) > (?, ?)").params(board, s.key(), s.player()).query(Long.class).single();
    }

    public void limitStatementTime(int millis) { template.execute("SET LOCAL statement_timeout = " + millis); }

    public ShardSlice around(String board, Standing s, int radius, long ahead) {
        List<Standing> above = db.sql("SELECT player_id, sort_key FROM board_best WHERE board_id = ? AND (sort_key, player_id) > (?, ?) ORDER BY sort_key, player_id LIMIT ?")
                .params(board, s.key(), s.player(), radius).query(STANDING).list();
        List<Standing> below = db.sql("SELECT player_id, sort_key FROM board_best WHERE board_id = ? AND (sort_key, player_id) < (?, ?) ORDER BY sort_key DESC, player_id DESC LIMIT ?")
                .params(board, s.key(), s.player(), radius).query(STANDING).list();
        return new ShardSlice(ahead, above.reversed(), below);
    }

    /** Streams a whole board without holding it in memory. Needs a transaction: outside of one the driver reads everything at once. */
    public void scan(String board, Consumer<Standing> each) {
        template.query(c -> {
            var p = c.prepareStatement("SELECT player_id, sort_key FROM board_best WHERE board_id = ?");
            p.setFetchSize(5_000);
            p.setString(1, board);
            return p;
        }, r -> { each.accept(new Standing(r.getString(1), r.getLong(2))); });
    }

    // ---- bans ----

    public boolean ban(String player, Instant now) {
        return db.sql("UPDATE player SET banned_at = coalesce(banned_at, ?), current_run = NULL WHERE id = ?").params(Timestamp.from(now), player).update() == 1;
    }

    public List<String> banned() { return db.sql("SELECT id FROM player WHERE banned_at IS NOT NULL").query(String.class).list(); }

    /** Final standings stay as they are: they were announced. */
    public int removeFromOpenBoards(String player) {
        return db.sql("DELETE FROM board_best USING board WHERE board.id = board_best.board_id AND board.closed_at IS NULL AND player_id = ?").param(player).update();
    }

    // ---- outbox ----

    public void enqueue(int shard, String kind, String player, long score, Instant achievedAt, Instant now) {
        db.sql("INSERT INTO projection_outbox (shard, kind, player_id, score, achieved_at, created_at) VALUES (?, ?, ?, ?, ?, ?)")
                .params(shard, kind, player, score, Timestamp.from(achievedAt), Timestamp.from(now)).update();
    }

    /** Takes a batch that no other node is working on. Only for shards that can be reached, so a dead node does not hold up the others. */
    public List<Outgoing> takeOutgoing(Set<Integer> shards, int limit) {
        return db.sql("SELECT * FROM projection_outbox WHERE shard IN (:shards) ORDER BY id LIMIT :limit FOR UPDATE SKIP LOCKED")
                .param("shards", shards).param("limit", limit)
                .query((r, n) -> new Outgoing(r.getLong("id"), r.getInt("shard"), r.getString("kind"), r.getString("player_id"), r.getLong("score"),
                        r.getTimestamp("achieved_at").toInstant())).list();
    }

    public void deleteOutgoing(Collection<Long> ids) {
        template.update("DELETE FROM projection_outbox WHERE id = ANY (?)", ps -> ps.setArray(1, ps.getConnection().createArrayOf("bigint", ids.toArray())));
    }

    public long outgoing() { return db.sql("SELECT count(*) FROM projection_outbox").query(Long.class).single(); }

    // ---- closing ----

    /** One board that is over and not closed. The row stays locked, and another node that looks at the same moment skips it. */
    public Optional<String> lockClosable(Instant endedBefore) {
        return db.sql("SELECT id FROM board WHERE closed_at IS NULL AND ends_at < ? ORDER BY ends_at LIMIT 1 FOR UPDATE SKIP LOCKED")
                .param(Timestamp.from(endedBefore)).query(String.class).optional();
    }

    public int archive(String board, int places) {
        return db.sql("""
                INSERT INTO final_standing (board_id, place, player_id, sort_key, medal)
                SELECT board_id, place, player_id, sort_key, CASE place WHEN 1 THEN 'GOLD' WHEN 2 THEN 'SILVER' WHEN 3 THEN 'BRONZE' END
                FROM (SELECT *, row_number() OVER (ORDER BY sort_key DESC, player_id DESC) AS place FROM board_best WHERE board_id = :board
                      ORDER BY sort_key DESC, player_id DESC LIMIT :places) best""").param("board", board).param("places", places).update();
    }

    public void markClosed(String board, Instant now) { db.sql("UPDATE board SET closed_at = ? WHERE id = ?").params(Timestamp.from(now), board).update(); }

    public boolean isClosed(String board) {
        return db.sql("SELECT closed_at IS NOT NULL FROM board WHERE id = ?").param(board).query(Boolean.class).optional().orElse(false);
    }

    public List<FinalStanding> finalStandings(String board, int limit) {
        return db.sql("SELECT place, player_id, sort_key, medal FROM final_standing WHERE board_id = ? ORDER BY place LIMIT ?").params(board, limit)
                .query((r, n) -> new FinalStanding(r.getInt(1), r.getString(2), r.getLong(3), r.getString(4))).list();
    }
}
