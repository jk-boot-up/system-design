package com.jkbootup.leaderboard.core;

import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32C;

/**
 * Gives every player one home shard, the same on every board. So one submission, which changes three boards, talks to one shard only.
 * CRC32C and not {@code hashCode()}: the value must be the same in other languages and in every version, because it decides where data lives.
 */
public record ShardRouter(int shards) {
    public ShardRouter {
        if (shards < 1) throw new IllegalArgumentException("at least one shard");
    }

    public int shardOf(String player) {
        CRC32C crc = new CRC32C();
        crc.update(player.getBytes(StandardCharsets.UTF_8));
        return (int) (crc.getValue() % shards);
    }
}
