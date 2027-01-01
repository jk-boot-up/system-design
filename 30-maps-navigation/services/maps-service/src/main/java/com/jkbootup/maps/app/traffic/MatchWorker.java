package com.jkbootup.maps.app.traffic;

import com.jkbootup.maps.app.MapsProperties;
import com.jkbootup.maps.app.shared.Log;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.app.shared.Wire;
import com.jkbootup.maps.app.shared.Worker;
import com.jkbootup.maps.core.match.HmmMatcher;
import com.jkbootup.maps.core.match.Observation;
import com.jkbootup.maps.core.match.VehicleTracker;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Positions by vehicle in, observations by region out. The places in the log are saved only after the observations are stored, so a crash in
 * between repeats work and never loses it. The short memory of each vehicle is not saved: after a crash its next few positions fill it again.
 */
@Component
@ConditionalOnProperty(name = "maps.role", havingValue = "traffic")
class MatchWorker extends Worker {
    private static final long FORGET_MILLIS = 300_000;

    private final MapsProperties properties;
    private final MapWorld world;
    private final Producer<byte[], byte[]> producer;
    private final Counter observations, damaged;

    MatchWorker(MapsProperties properties, MapWorld world, Producer<byte[], byte[]> producer, MeterRegistry meters) {
        this.properties = properties;
        this.world = world;
        this.producer = producer;
        this.observations = meters.counter("maps.observations", "stage", "matched");
        this.damaged = meters.counter("maps.messages.damaged", "topic", Wire.POSITIONS);
    }

    @Override protected void work() throws Exception {
        Log.createTopics(properties.kafka());
        HmmMatcher matcher = new HmmMatcher(world.graph(), world.grid());
        Map<Long, VehicleTracker> vehicles = new HashMap<>();
        long newest = 0, lastSweep = 0;
        try (var consumer = Log.consumer(properties.kafka(), "maps-matcher")) {
            consumer.subscribe(List.of(Wire.POSITIONS));
            while (isRunning()) {
                ConsumerRecords<byte[], byte[]> records = consumer.poll(Duration.ofMillis(300));
                if (records.isEmpty()) continue;
                Map<Integer, List<Observation>> byRegion = new TreeMap<>();
                for (ConsumerRecord<byte[], byte[]> r : records) {
                    Wire.Positions p;
                    try { p = Wire.positions(r.value()); }
                    catch (RuntimeException e) { damaged.increment(); continue; }      // one bad message must not stop the city
                    VehicleTracker tracker = vehicles.computeIfAbsent(p.vehicle(), v -> new VehicleTracker(world.graph(), v));
                    for (HmmMatcher.Point q : p.points()) {
                        newest = Math.max(newest, q.atMillis());
                        for (Observation o : tracker.add(q, matcher)) byRegion.computeIfAbsent(world.regionOf(o.edge()), k -> new ArrayList<>()).add(o);
                    }
                }
                List<Future<RecordMetadata>> sent = new ArrayList<>();
                byRegion.forEach((region, list) -> {
                    observations.increment(list.size());
                    sent.add(producer.send(new ProducerRecord<>(Wire.OBSERVATIONS, region % Wire.PARTITIONS, new byte[] {region.byteValue()}, Wire.observations(world.city().edition(), list))));
                });
                for (Future<RecordMetadata> f : sent) f.get(5, TimeUnit.SECONDS);
                consumer.commitSync();
                if (newest - lastSweep > 60_000) {
                    long limit = newest - FORGET_MILLIS;
                    vehicles.values().removeIf(v -> v.newestMillis() < limit);
                    lastSweep = newest;
                }
            }
        }
    }
}
