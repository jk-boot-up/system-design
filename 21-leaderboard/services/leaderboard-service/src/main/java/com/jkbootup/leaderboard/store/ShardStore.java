package com.jkbootup.leaderboard.store;

import com.jkbootup.leaderboard.core.BoardWindow;
import com.jkbootup.leaderboard.core.RankSummary;
import com.jkbootup.leaderboard.core.ShardSlice;
import com.jkbootup.leaderboard.core.Standing;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;

/**
 * The fast copy of the boards, cut into shards by player. It may lose everything at any time: PostgreSQL can fill it again.
 *
 * <p>A shard that lost its data must not answer as if the board were empty. So every shard is "cold" until somebody has filled it and said so, and every
 * read of a cold or unreachable shard throws {@link BoardUnavailableException}. A board with one shard missing is a wrong board, so there are no partial answers.
 *
 * <p>There are two implementations with one contract test: Redis sorted sets and the skip list of this repository.
 */
public interface ShardStore extends AutoCloseable {
    int shards();

    /** Raises the player's key on every given board, never lowers it, and ignores banned players. Works on cold shards too. */
    void raise(String player, List<Entry> entries);

    record Entry(BoardWindow board, long key) {}

    /** Removes the player from the boards and keeps them out from now on. */
    void ban(String player, List<BoardWindow> boards);

    OptionalLong key(BoardWindow board, String player);

    /** The best {@code k} of every shard. */
    List<List<Standing>> heads(BoardWindow board, int k);

    List<ShardSlice> around(BoardWindow board, Standing point, int radius);

    List<RankSummary.Sample> samples(BoardWindow board, double epsilon);

    // ---- filling a cold shard ----

    /** @return the reachable shards; unreachable ones are left out */
    Set<Integer> reachable();

    boolean isWarm(int shard);

    /** @return a token that {@link #finishLoading} wants back */
    String beginLoading(int shard);

    void load(int shard, BoardWindow board, List<Standing> rows);

    void loadBans(int shard, List<String> players);

    /** @return false when the shard lost its data since {@link #beginLoading}, so the loading was for nothing */
    boolean finishLoading(int shard, String token);

    @Override void close();
}
