package com.jkbootup.proximity.places;

import com.jkbootup.proximity.geo.Point;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.lettuce.core.SetArgs;
import io.lettuce.core.cluster.api.async.RedisClusterAsyncCommands;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Names and categories of the places that a search found. The key holds the id <em>and the version</em> that the index knows, so an entry never
 * becomes wrong and nothing has to be deleted from the cache; old versions leave by their time to live.
 */
@Component
class Details {
    private static final Logger log = LoggerFactory.getLogger(Details.class);
    /** After some failures in a row Redis is left alone for this long. Otherwise every search would first wait for its timeout. */
    private static final long REST_NANOS = 1_000_000_000L;
    /** One slow answer is no reason: a short pause anywhere would send the whole load of a second to the database, and that is how a hiccup becomes an outage. */
    private static final int FAILURES_TO_REST = 3;

    private final StringRedisTemplate redis;
    private final PlaceStore store;
    private final JsonMapper json;
    private final PlacesProperties props;
    private final Counter hits, misses, failures;
    private final AtomicLong restUntil = new AtomicLong(System.nanoTime());
    private final AtomicInteger failedInARow = new AtomicInteger();

    Details(StringRedisTemplate redis, PlaceStore store, JsonMapper json, PlacesProperties props, MeterRegistry metrics) {
        this.redis = redis;
        this.store = store;
        this.json = json;
        this.props = props;
        this.hits = metrics.counter("places.details", "result", "hit");
        this.misses = metrics.counter("places.details", "result", "miss");
        this.failures = metrics.counter("places.details.cache.failures");
    }

    static String key(long id, int version) { return "place:" + id + ":v" + version; }

    /** @param complete false when the database did not answer and the cache did not hold everything */
    record Found(Map<Long, Place> places, boolean complete) {}

    Found of(Collection<Point> points) {
        if (points.isEmpty()) return new Found(Map.of(), true);
        Map<Long, Place> found = new HashMap<>();
        List<Point> asked = List.copyOf(points);
        boolean cache = System.nanoTime() - restUntil.get() >= 0;
        if (cache) {
            try {
                List<String> values = redis.opsForValue().multiGet(asked.stream().map(p -> key(p.id(), p.version())).toList());
                for (String v : values) if (v != null) { Place p = json.readValue(v, Place.class); found.put(p.id(), p); }
                failedInARow.set(0);
            } catch (DataAccessException e) {
                cache = rest(e);
            }
        }
        hits.increment(found.size());
        List<Long> missing = asked.stream().map(Point::id).filter(id -> !found.containsKey(id)).toList();
        if (missing.isEmpty()) return new Found(found, true);
        misses.increment(missing.size());
        List<Place> read;
        try {
            read = store.findAll(missing);
        } catch (DataAccessException e) {
            if (found.isEmpty()) throw e;
            log.warn("the database does not answer; {} of {} places are shown from the cache", found.size(), asked.size());
            return new Found(found, false);
        }
        for (Place p : read) found.put(p.id(), p);
        if (cache) remember(read);
        return new Found(found, true);
    }

    /**
     * Nobody waits for this. It goes over the connection that all searches share: a pipeline of Spring would open a new connection each time, and under load Redis then
     * refuses them. When a write is lost, the next search reads that place from the database once more.
     */
    private void remember(List<Place> places) {
        try {
            redis.execute((RedisCallback<Object>) c -> {
                @SuppressWarnings("unchecked") var shared = (RedisClusterAsyncCommands<byte[], byte[]>) c.getNativeConnection();
                // The version of the row that was read, not the one that was asked for: the row may be newer than this node's index.
                for (Place p : places) shared.set(key(p.id(), p.version()).getBytes(StandardCharsets.UTF_8), json.writeValueAsBytes(p), SetArgs.Builder.ex(props.detailsTtl()));
                return null;
            });
        } catch (DataAccessException e) {
            rest(e);
        }
    }

    private boolean rest(DataAccessException e) {
        failures.increment();
        if (failedInARow.incrementAndGet() < FAILURES_TO_REST) return false;       // this search reads from the database, the next one asks the cache again
        failedInARow.set(0);
        restUntil.set(System.nanoTime() + REST_NANOS);
        log.warn("the details cache does not answer, reading from the database for a second: {}", e.getMessage());
        return false;
    }
}
