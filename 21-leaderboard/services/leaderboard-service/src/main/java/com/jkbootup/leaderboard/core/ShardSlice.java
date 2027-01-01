package com.jkbootup.leaderboard.core;

import java.util.List;

/**
 * What one shard knows about a point on the board.
 *
 * @param ahead how many of its players stand ahead of the point
 * @param above the closest of those, best first
 * @param below the closest behind the point, best first, without the player at the point
 */
public record ShardSlice(long ahead, List<Standing> above, List<Standing> below) {}
