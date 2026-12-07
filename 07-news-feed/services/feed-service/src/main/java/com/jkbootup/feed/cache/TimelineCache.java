package com.jkbootup.feed.cache;

import com.jkbootup.feed.FeedProperties;
import com.jkbootup.feed.core.SnowflakeId;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * The pushed part of each user's feed: a Redis sorted set {@code feed:{user}} of post ids. Score = the post's creation millisecond
 * (a Snowflake id does not fit a double exactly, a millisecond count does); the member is the id zero-padded to 19 digits so equal
 * scores sort by id. A second key {@code feed:built:{user}} says the timeline has been built: a user whose timeline is absent is
 * rebuilt from the database on the next read, and fan-out skips them (no work for inactive users).
 */
@Component
public class TimelineCache {
    private static final DefaultRedisScript<Long> PUSH = new DefaultRedisScript<>("""
            if redis.call('EXISTS', KEYS[2]) == 0 then return 0 end
            redis.call('ZADD', KEYS[1], ARGV[1], ARGV[2])
            redis.call('ZREMRANGEBYRANK', KEYS[1], 0, -(tonumber(ARGV[3]) + 1))
            redis.call('EXPIRE', KEYS[1], ARGV[4])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final FeedProperties props;

    public TimelineCache(StringRedisTemplate redis, FeedProperties props) {
        this.redis = redis;
        this.props = props;
    }

    static String key(String user) { return "feed:" + user; }

    static String builtKey(String user) { return "feed:built:" + user; }

    static String member(long id) { return String.format("%019d", id); }

    private long ttlSeconds() { return props.timelineTtl().toSeconds(); }

    public boolean isBuilt(String user) {
        return Boolean.TRUE.equals(redis.hasKey(builtKey(user)));
    }

    /** Adds a post id to the timeline if (and only if) the timeline is built. @return whether it was added */
    public boolean push(String user, long postId) {
        Long r = redis.execute(PUSH, List.of(key(user), builtKey(user)), String.valueOf(SnowflakeId.timeMillis(postId)), member(postId), String.valueOf(props.timelineSize()), String.valueOf(ttlSeconds()));
        return r != null && r == 1;
    }

    public void build(String user, List<Long> postIds) {
        redis.delete(key(user));
        for (long id : postIds) redis.opsForZSet().add(key(user), member(id), SnowflakeId.timeMillis(id));
        redis.opsForZSet().removeRange(key(user), 0, -(props.timelineSize() + 1L));
        redis.opsForValue().set(builtKey(user), "1", Duration.ofSeconds(ttlSeconds()));
        if (!postIds.isEmpty()) redis.expire(key(user), Duration.ofSeconds(ttlSeconds()));
    }

    /** Adds ids to an already built timeline (used when following someone). */
    public void addAll(String user, List<Long> postIds) {
        for (long id : postIds) push(user, id);
    }

    public void remove(String user, List<Long> postIds) {
        if (postIds.isEmpty()) return;
        redis.opsForZSet().remove(key(user), postIds.stream().map(TimelineCache::member).toArray());
    }

    /** Up to {@code limit} ids strictly below the cursor, newest first. Also keeps the timeline alive. */
    public List<Long> range(String user, Long cursorExclusive, int limit) {
        double max = cursorExclusive == null ? Double.POSITIVE_INFINITY : SnowflakeId.timeMillis(cursorExclusive);
        Set<String> raw = redis.opsForZSet().reverseRangeByScore(key(user), Double.NEGATIVE_INFINITY, max, 0, limit + 64L);
        List<Long> out = new ArrayList<>();
        if (raw != null) for (String m : raw) {
            long id = Long.parseLong(m);
            if (cursorExclusive != null && id >= cursorExclusive) continue;
            out.add(id);
            if (out.size() == limit) break;
        }
        redis.expire(key(user), Duration.ofSeconds(ttlSeconds()));
        redis.expire(builtKey(user), Duration.ofSeconds(ttlSeconds()));
        return out;
    }

    public long size(String user) {
        Long n = redis.opsForZSet().zCard(key(user));
        return n == null ? 0 : n;
    }
}
