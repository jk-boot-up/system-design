package com.jkbootup.ride.geo;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Driver positions in Redis: a hash {@code drv:{id}} per driver (expires after 2 minutes without an update, so abandoned drivers vanish
 * by themselves) and a set {@code cell:{geohash}} of driver ids per cell. Cell sets may briefly hold ids whose hash expired; queries skip
 * and remove them.
 */
@Component
public class RedisDirectory implements GeoIndex.Directory {
    private static final Duration TTL = Duration.ofMinutes(2);

    private final StringRedisTemplate redis;

    public RedisDirectory(StringRedisTemplate redis) { this.redis = redis; }

    private static String drv(String id) { return "drv:" + id; }

    private static String cell(String c) { return "cell:" + c; }

    @Override
    public Optional<GeoIndex.Loc> get(String id) {
        Map<Object, Object> h = redis.opsForHash().entries(drv(id));
        if (h.isEmpty()) return Optional.empty();
        return Optional.of(new GeoIndex.Loc(Double.parseDouble((String) h.get("lat")), Double.parseDouble((String) h.get("lon")), Long.parseLong((String) h.get("ts")),
                (String) h.get("cell"), "1".equals(h.get("av"))));
    }

    @Override
    public void put(String id, GeoIndex.Loc l) {
        Map<String, String> h = new HashMap<>();
        h.put("lat", Double.toString(l.lat()));
        h.put("lon", Double.toString(l.lon()));
        h.put("ts", Long.toString(l.updatedAtMs()));
        h.put("cell", l.cell());
        h.put("av", l.available() ? "1" : "0");
        redis.opsForHash().putAll(drv(id), h);
        redis.expire(drv(id), TTL);
    }

    @Override
    public void remove(String id) { redis.delete(drv(id)); }

    @Override
    public void addToCell(String c, String id) { redis.opsForSet().add(cell(c), id); }

    @Override
    public void removeFromCell(String c, String id) { redis.opsForSet().remove(cell(c), id); }

    @Override
    public Map<String, Set<String>> members(Set<String> cells) {
        List<String> ordered = List.copyOf(cells);
        List<Object> results = redis.executePipelined((org.springframework.data.redis.core.RedisCallback<Object>) conn -> {
            for (String c : ordered) conn.setCommands().sMembers(cell(c).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return null;
        });
        Map<String, Set<String>> out = new HashMap<>();
        for (int i = 0; i < ordered.size(); i++) {
            Object r = results.get(i);
            if (r instanceof Set<?> s && !s.isEmpty()) {
                Set<String> ids = new java.util.HashSet<>();
                for (Object o : s) ids.add(o instanceof byte[] b ? new String(b, java.nio.charset.StandardCharsets.UTF_8) : o.toString());
                out.put(ordered.get(i), ids);
            }
        }
        return out;
    }
}
