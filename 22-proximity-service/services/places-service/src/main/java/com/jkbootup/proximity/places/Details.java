package com.jkbootup.proximity.places;

import com.jkbootup.proximity.geo.Point;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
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
    /** After a failure Redis is left alone for this long. Otherwise every search would first wait for its timeout. */
    private static final long REST_NANOS = 1_000_000_000L;

    private final StringRedisTemplate redis;
    private final PlaceStore store;
    private final JsonMapper json;
    private final PlacesProperties props;
    private final Counter hits, misses, failures;
    private final AtomicLong restUntil = new AtomicLong(System.nanoTime());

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

    private void remember(List<Place> places) {
        List<Place> all = new ArrayList<>(places);
        try {
            redis.executePipelined((org.springframework.data.redis.core.RedisCallback<Object>) c -> {
                // The version of the row that was read, not the one that was asked for: the row may be newer than this node's index.
                for (Place p : all) c.stringCommands().setEx(key(p.id(), p.version()).getBytes(), props.detailsTtl().toSeconds(), json.writeValueAsBytes(p));
                return null;
            });
        } catch (DataAccessException e) {
            rest(e);
        }
    }

    private boolean rest(DataAccessException e) {
        failures.increment();
        restUntil.set(System.nanoTime() + REST_NANOS);
        log.warn("the details cache does not answer, reading from the database for a second: {}", e.getMessage());
        return false;
    }
}
