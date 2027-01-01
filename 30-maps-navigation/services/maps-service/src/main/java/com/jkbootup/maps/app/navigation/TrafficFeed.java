package com.jkbootup.maps.app.navigation;

import com.jkbootup.maps.app.MapsProperties;
import com.jkbootup.maps.app.shared.Log;
import com.jkbootup.maps.app.shared.Wire;
import com.jkbootup.maps.app.shared.Worker;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Reads the newest speeds of every region. Every node reads all of them, so there is no consumer group; it starts at the beginning, which is short,
 * because the log keeps only the newest value per region. A node that starts therefore knows the traffic within a second.
 */
@Component
@ConditionalOnProperty(name = "maps.role", havingValue = "navigation", matchIfMissing = true)
class TrafficFeed extends Worker {
    private final MapsProperties properties;
    private final RoadsNow roads;

    TrafficFeed(MapsProperties properties, RoadsNow roads) {
        this.properties = properties;
        this.roads = roads;
    }

    @Override protected void work() throws Exception {
        Log.createTopics(properties.kafka());
        try (var consumer = Log.consumer(properties.kafka(), null)) {
            List<TopicPartition> all = List.of(new TopicPartition(Wire.SPEEDS, 0));
            consumer.assign(all);
            consumer.seekToBeginning(all);
            while (isRunning())
                for (ConsumerRecord<byte[], byte[]> r : consumer.poll(Duration.ofMillis(300)))
                    try { roads.report(Wire.speeds(r.value())); }
                    catch (RuntimeException e) { log.warn("skipping a damaged speed report at {}", r.offset()); }
        }
    }
}
