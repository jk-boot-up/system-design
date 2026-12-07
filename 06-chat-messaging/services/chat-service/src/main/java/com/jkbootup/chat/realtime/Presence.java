package com.jkbootup.chat.realtime;

import com.jkbootup.chat.ChatProperties;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Who is online. One sorted set per user, {@code presence:{user}}, members are connection ids and the score is the instant the entry
 * expires. A heartbeat pushes the score forward; closing removes the entry; a node that dies simply stops heartbeating, so its users
 * go offline after the TTL without any cleanup. A user is online if any of their entries has not expired.
 */
@Component
public class Presence {
    private final StringRedisTemplate redis;
    private final Clock clock;
    private final ChatProperties props;

    public Presence(StringRedisTemplate redis, Clock clock, ChatProperties props) {
        this.redis = redis;
        this.clock = clock;
        this.props = props;
    }

    private static String key(String userId) { return "presence:" + userId; }

    public void heartbeat(String userId, String connectionId) {
        long now = clock.millis();
        var ops = redis.opsForZSet();
        ops.add(key(userId), connectionId, now + props.presenceTtl().toMillis());
        ops.removeRangeByScore(key(userId), 0, now);
        redis.expire(key(userId), props.presenceTtl().multipliedBy(3));
    }

    public void disconnect(String userId, String connectionId) {
        redis.opsForZSet().remove(key(userId), connectionId);
    }

    public boolean isOnline(String userId) {
        Long n = redis.opsForZSet().count(key(userId), clock.millis() + 1, Double.POSITIVE_INFINITY);
        return n != null && n > 0;
    }

    public Map<String, Boolean> online(List<String> userIds) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (String u : userIds) out.put(u, isOnline(u));
        return out;
    }
}
