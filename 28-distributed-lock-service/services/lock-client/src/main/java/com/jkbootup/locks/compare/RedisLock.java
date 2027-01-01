package com.jkbootup.locks.compare;

import redis.clients.jedis.RedisClient;
import redis.clients.jedis.params.SetParams;

import java.util.List;

/**
 * The usual lock on a single Redis: a key that expires. Quick and simple, but the key is gone when Redis restarts without having written it, and the
 * lock has no number that grows, so a store cannot tell an old holder from the present one.
 */
public final class RedisLock {
    // Delete only what is still ours; without the comparison a late release would remove the lock of the next holder.
    private static final String RELEASE = "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end";

    private final RedisClient redis;

    public RedisLock(RedisClient redis) {
        this.redis = redis;
    }

    public boolean acquire(String lock, String holder, long ttlMs) {
        return "OK".equals(redis.set(lock, holder, SetParams.setParams().nx().px(ttlMs)));
    }

    public boolean release(String lock, String holder) {
        return Long.valueOf(1).equals(redis.eval(RELEASE, List.of(lock), List.of(holder)));
    }
}
