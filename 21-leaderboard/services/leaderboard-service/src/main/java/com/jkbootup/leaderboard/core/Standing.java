package com.jkbootup.leaderboard.core;

/**
 * One line of a board: a player and the number the board is ordered by (see {@link RankKey}).
 *
 * <p>The natural order is the order of the board: the best comes first. Two equal keys mean "same score in the same second"; then the larger
 * player id comes first. That last rule is not fair, only fixed: every shard, Redis, PostgreSQL and this class must agree on it, or a player
 * would be counted twice or not at all when shards are added up. Redis already orders equal scores by the bytes of the member, so we follow it.
 */
public record Standing(String player, long key) implements Comparable<Standing> {
    @Override
    public int compareTo(Standing other) {
        int byKey = Long.compare(other.key, key);
        return byKey != 0 ? byKey : other.player.compareTo(player);     // ids are ASCII, so this is the order of the bytes
    }
}
