package com.jkbootup.maps.app.traffic;

import com.jkbootup.maps.app.MapsProperties;
import com.jkbootup.maps.app.shared.Log;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.app.shared.Wire;
import com.jkbootup.maps.app.shared.Worker;
import com.jkbootup.maps.core.match.Observation;
import com.jkbootup.maps.core.route.NestedDissection;
import com.jkbootup.maps.core.traffic.RegionAggregator;
import com.jkbootup.maps.core.traffic.RegionSpeeds;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.*;

/**
 * Observations in, the present speeds of whole regions out. It keeps the last five minutes in memory and saves nothing: whoever takes over a
 * partition reads those five minutes of the log again and arrives at the same numbers. It publishes a region only after it has caught up,
 * otherwise a restart would look as if all cars had vanished.
 */
@Component
@ConditionalOnProperty(name = "maps.role", havingValue = "traffic")
class AggregateWorker extends Worker {
    private final MapsProperties properties;
    private final MapWorld world;
    private final Producer<byte[], byte[]> producer;
    private final Clock clock;
    private final Counter counted, ignored, damaged;

    AggregateWorker(MapsProperties properties, MapWorld world, Producer<byte[], byte[]> producer, Clock clock, MeterRegistry meters) {
        this.properties = properties;
        this.world = world;
        this.producer = producer;
        this.clock = clock;
        this.counted = meters.counter("maps.observations", "stage", "counted");
        this.ignored = meters.counter("maps.observations", "stage", "repeated-or-late");
        this.damaged = meters.counter("maps.messages.damaged", "topic", Wire.OBSERVATIONS);
    }

    private final class Owned {
        final Map<Integer, RegionAggregator> regions = new TreeMap<>();
        final long caughtUpAt;
        Owned(int partition, long caughtUpAt) {
            this.caughtUpAt = caughtUpAt;
            for (int r = partition; r < NestedDissection.REGIONS; r += Wire.PARTITIONS) regions.put(r, new RegionAggregator(r, world.city().edition()));
        }
    }

    @Override protected void work() throws Exception {
        Log.createTopics(properties.kafka());
        Map<TopicPartition, Owned> owned = new HashMap<>();
        try (var consumer = Log.consumer(properties.kafka(), "maps-aggregator")) {
            consumer.subscribe(List.of(Wire.OBSERVATIONS), new ConsumerRebalanceListener() {
                @Override public void onPartitionsRevoked(Collection<TopicPartition> gone) { gone.forEach(owned::remove); }
                @Override public void onPartitionsAssigned(Collection<TopicPartition> mine) { takeOver(consumer, mine, owned); }
            });
            long next = 0;
            while (isRunning()) {
                for (ConsumerRecord<byte[], byte[]> r : consumer.poll(Duration.ofMillis(300))) count(owned.get(new TopicPartition(r.topic(), r.partition())), r.value());
                long now = clock.millis();
                if (now < next) continue;
                next = now + properties.publishEvery().toMillis();
                owned.forEach((partition, o) -> { if (consumer.position(partition) >= o.caughtUpAt) o.regions.values().forEach(a -> publish(a.speeds(now))); });
            }
        }
    }

    private void takeOver(Consumer<byte[], byte[]> consumer, Collection<TopicPartition> mine, Map<TopicPartition, Owned> owned) {
        Map<TopicPartition, Long> since = new HashMap<>(), ends = consumer.endOffsets(mine);
        for (TopicPartition p : mine) since.put(p, clock.millis() - RegionAggregator.WINDOW_MILLIS);
        consumer.offsetsForTimes(since).forEach((p, o) -> {
            consumer.seek(p, o == null ? ends.get(p) : o.offset());
            owned.put(p, new Owned(p.partition(), ends.get(p)));
            log.info("taking over partition {}: reading from {} to {}", p.partition(), o == null ? ends.get(p) : o.offset(), ends.get(p));
        });
    }

    private void count(Owned o, byte[] value) {
        try {
            Wire.Observed seen = Wire.observations(value);
            if (o == null || seen.edition() != world.city().edition().hashCode()) return;
            for (Observation x : seen.observations()) (o.regions.get(world.regionOf(x.edge())).add(x) ? counted : ignored).increment();
        } catch (IllegalArgumentException e) {
            damaged.increment();
        }
    }

    /** Not waited for: if it is lost, the next one, a few seconds later, says everything again. */
    private void publish(RegionSpeeds s) {
        producer.send(new ProducerRecord<>(Wire.SPEEDS, 0, new byte[] {(byte) s.region()}, Wire.speeds(s)));
    }
}
