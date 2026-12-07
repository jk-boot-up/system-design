package com.jkbootup.typeahead.service;

import com.jkbootup.typeahead.TypeaheadProperties;
import com.jkbootup.typeahead.core.QueryText;
import com.jkbootup.typeahead.store.QueryStore;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Turns completed searches into counts. Searches are NOT written one by one: they are counted in memory and flushed to the database in one
 * batch per second, so the database sees one statement per second per node however many searches arrive. Counting is also where abuse is
 * stopped: a user's searches are rate limited and the same user repeating the same query within a minute counts once, so a script cannot
 * push a query into everybody's suggestions.
 */
@Service
public class IngestService {
    private static final Logger log = LoggerFactory.getLogger(IngestService.class);

    public enum Outcome { ACCEPTED, DUPLICATE, THROTTLED, INVALID, DROPPED }

    private final QueryStore store;
    private final TypeaheadProperties props;
    private final Clock clock;
    private final ConcurrentHashMap<String, Long> buffer = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> lastSeen = new ConcurrentHashMap<>();       // user\0query -> time of last counted search
    private final ConcurrentHashMap<String, long[]> perUser = new ConcurrentHashMap<>();      // user -> {minute, count}
    public final AtomicLong dropped = new AtomicLong();

    public IngestService(QueryStore store, TypeaheadProperties props, Clock clock) {
        this.store = store;
        this.props = props;
        this.clock = clock;
    }

    public Outcome record(String user, String raw) {
        Optional<String> q = QueryText.query(raw, props.maxQueryLength());
        if (q.isEmpty()) return Outcome.INVALID;
        long now = clock.millis();
        long minute = now / 60_000;
        long[] w = perUser.compute(user, (u, old) -> old == null || old[0] != minute ? new long[] {minute, 1} : new long[] {minute, old[1] + 1});
        if (w[1] > props.userSearchesPerMinute()) return Outcome.THROTTLED;
        String key = user + '\0' + q.get();
        Long prev = lastSeen.put(key, now);
        if (prev != null && now - prev < props.dedupeWindow().toMillis()) return Outcome.DUPLICATE;
        if (buffer.size() >= props.bufferMax() && !buffer.containsKey(q.get())) { dropped.incrementAndGet(); return Outcome.DROPPED; }
        buffer.merge(q.get(), 1L, Long::sum);
        return Outcome.ACCEPTED;
    }

    public int buffered() { return buffer.size(); }

    @Scheduled(fixedDelayString = "${typeahead.flush-interval:1s}")
    void tick() {
        if (props.jobsEnabled()) flush();
    }

    /** Writes what has been counted. A key is removed from the map before it is read, so a search arriving meanwhile starts a new count instead of being lost. */
    public int flush() {
        Map<String, Long> batch = new HashMap<>();
        for (String k : buffer.keySet()) {
            Long v = buffer.remove(k);
            if (v != null) batch.put(k, v);
        }
        long now = clock.millis();
        lastSeen.values().removeIf(t -> now - t > props.dedupeWindow().toMillis());
        perUser.values().removeIf(w -> w[0] < now / 60_000);
        if (batch.isEmpty()) return 0;
        try {
            store.add(batch, clock.instant(), props.halfLife().toSeconds());
        } catch (RuntimeException e) {
            log.warn("flush failed, keeping {} counts for the next attempt: {}", batch.size(), e.toString());
            batch.forEach((k, v) -> buffer.merge(k, v, Long::sum));
        }
        return batch.size();
    }
}
