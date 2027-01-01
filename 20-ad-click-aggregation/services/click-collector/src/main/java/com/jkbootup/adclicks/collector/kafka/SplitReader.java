package com.jkbootup.adclicks.collector.kafka;

import com.jkbootup.adclicks.collector.CollectorProperties;
import com.jkbootup.adclicks.collector.core.SplitTable;
import com.jkbootup.adclicks.collector.core.SplitTable.AdSplit;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Follows the topic with the split decisions. A collector takes traffic only after it has read all of them once. */
@Component("splits")
public class SplitReader implements HealthIndicator {
    private static final Logger log = LoggerFactory.getLogger(SplitReader.class);
    static final String TOPIC = "ad-splits";

    private final CollectorProperties settings;
    private final JsonMapper json;
    private final SplitTable table = new SplitTable();
    private final Thread thread = Thread.ofPlatform().name("split-reader").daemon().unstarted(this::follow);
    private volatile boolean running = true, complete;

    public SplitReader(CollectorProperties settings, JsonMapper json) {
        this.settings = settings;
        this.json = json;
    }

    @PostConstruct
    void start() {
        thread.start();
    }

    @PreDestroy
    void stop() throws InterruptedException {
        running = false;
        thread.join(3_000);
    }

    private void follow() {
        while (running) {
            try {
                read();
            } catch (RuntimeException e) {
                log.warn("the split decisions cannot be read: {}", e.toString());
                try {
                    Thread.sleep(2_000);
                } catch (InterruptedException interrupted) {
                    return;
                }
            }
        }
    }

    private void read() {
        Properties p = new Properties();
        p.put("bootstrap.servers", settings.bootstrap());
        p.put("enable.auto.commit", "false");
        p.put("auto.offset.reset", "earliest");
        p.put("default.api.timeout.ms", "5000");
        TopicPartition topic = new TopicPartition(TOPIC, 0);
        try (KafkaConsumer<String, byte[]> consumer = new KafkaConsumer<>(p, new StringDeserializer(), new ByteArrayDeserializer())) {
            consumer.assign(List.of(topic));
            consumer.seekToBeginning(List.of(topic));
            long end = consumer.endOffsets(List.of(topic)).get(topic);
            while (running) {
                for (ConsumerRecord<String, byte[]> r : consumer.poll(Duration.ofMillis(500))) {
                    if (r.value() != null) table.put(json.readValue(r.value(), AdSplit.class));
                }
                if (!complete && consumer.position(topic) >= end) complete = true;
            }
        }
    }

    public SplitTable table() {
        return table;
    }

    @Override
    public Health health() {
        return complete ? Health.up().build() : Health.outOfService().withDetail("reason", "split decisions not read yet").build();
    }
}
