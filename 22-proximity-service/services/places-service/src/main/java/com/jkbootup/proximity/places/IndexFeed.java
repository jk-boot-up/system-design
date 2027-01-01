package com.jkbootup.proximity.places;

import com.jkbootup.proximity.geo.SpatialIndex;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps this node's index equal to the table. At the start: note the horizon, load every row, then follow the changes from the noted horizon.
 * Changes made during the load are read a second time, which does no harm because putting a point twice is the same as once.
 */
@Component("index")
public class IndexFeed implements HealthIndicator {
    private static final Logger log = LoggerFactory.getLogger(IndexFeed.class);

    private final PlaceStore store;
    private final SpatialIndex index;
    private final PlacesProperties props;
    private final Clock clock;
    private final Counter applied, failed;
    private volatile Instant current;                                     // the index held everything committed at this moment
    private long horizon = -1;                                            // -1: not loaded yet; only touched by the feed

    IndexFeed(PlaceStore store, SpatialIndex index, PlacesProperties props, Clock clock, MeterRegistry metrics) {
        this.store = store;
        this.index = index;
        this.props = props;
        this.clock = clock;
        this.applied = metrics.counter("places.index.changes");
        this.failed = metrics.counter("places.index.feed.failures");
        Gauge.builder("places.index.size", index, SpatialIndex::size).register(metrics);
        Gauge.builder("places.index.age.seconds", this, f -> f.age().toMillis() / 1e3).description("time since the index was known to be up to date").register(metrics);
    }

    @Scheduled(fixedDelayString = "${places.poll-interval}")
    void poll() {
        try {
            step();
        } catch (RuntimeException e) {
            // The database is away. The index in memory goes on answering; the age tells how old it is.
            failed.increment();
            log.warn("the index feed could not read changes, the index is {} s old: {}", age().toSeconds(), e.getMessage());
        }
    }

    /** One step of the feed; tests call it directly. @return how many changes were applied */
    public synchronized int step() {
        Instant asked = clock.instant();
        if (horizon < 0) {
            if (props.seedCount() > 0) log.info("seeded {} generated places", store.seed(props.seedCount()));
            long from = store.horizon(), t = System.nanoTime();
            store.loadAll(index::put);
            horizon = from;
            log.info("index {} loaded: {} places in {} ms", index.name(), index.size(), (System.nanoTime() - t) / 1_000_000);
        }
        PlaceStore.Changes c = store.changesSince(horizon);
        for (var change : c.rows()) if (change.deleted()) index.remove(change.point().id()); else index.put(change.point());
        horizon = c.to();
        applied.increment(c.rows().size());
        current = asked;
        return c.rows().size();
    }

    Duration age() { return current == null ? Duration.ofDays(1) : Duration.between(current, clock.instant()); }

    /** Ready once loaded, and ready for ever after: an index some minutes old is far better than no search, and all nodes would go away together. */
    @Override
    public Health health() {
        return (current == null ? Health.outOfService() : Health.up()).withDetail("places", index.size()).withDetail("ageSeconds", age().toSeconds()).build();
    }
}
