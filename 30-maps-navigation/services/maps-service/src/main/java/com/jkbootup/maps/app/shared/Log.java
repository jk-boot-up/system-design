package com.jkbootup.maps.app.shared;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

/** Connections to Kafka with the few settings that matter, in one place. */
public final class Log {
    private Log() {}

    public static KafkaProducer<byte[], byte[]> producer(String servers) {
        return new KafkaProducer<>(Map.of(
                "bootstrap.servers", servers,
                "acks", "all",
                "linger.ms", 5,
                "compression.type", "lz4",
                "max.block.ms", 1_500,            // a request must not hang when the broker is away
                "request.timeout.ms", 1_500,
                "delivery.timeout.ms", 2_500,
                "buffer.memory", 8 << 20), new ByteArraySerializer(), new ByteArraySerializer());
    }

    /** @param group null for a reader that keeps no place and is not part of a group */
    public static KafkaConsumer<byte[], byte[]> consumer(String servers, String group) {
        java.util.HashMap<String, Object> c = new java.util.HashMap<>(Map.of(
                "bootstrap.servers", servers,
                "enable.auto.commit", false,
                "auto.offset.reset", "earliest",
                "session.timeout.ms", 10_000,
                "heartbeat.interval.ms", 3_000,
                "max.poll.records", 500,
                "fetch.max.bytes", 8 << 20));
        if (group != null) c.put("group.id", group);
        return new KafkaConsumer<>(c, new ByteArrayDeserializer(), new ByteArrayDeserializer());
    }

    public static void createTopics(String servers) throws InterruptedException, ExecutionException {
        // Positions tell where people were, so they live for an hour and no longer. Speeds are a table: only the newest value per region is kept.
        List<NewTopic> topics = List.of(
                new NewTopic(Wire.POSITIONS, Wire.PARTITIONS, (short) 1).configs(Map.of("retention.ms", "3600000", "segment.ms", "600000")),
                new NewTopic(Wire.OBSERVATIONS, Wire.PARTITIONS, (short) 1).configs(Map.of("retention.ms", "3600000", "segment.ms", "600000")),
                new NewTopic(Wire.SPEEDS, 1, (short) 1).configs(Map.of("cleanup.policy", "compact", "segment.ms", "600000", "min.cleanable.dirty.ratio", "0.2")));
        // Without "none" the admin client asks for the brokers' addresses again without any pause while they are away, and burns a whole core.
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", servers, "request.timeout.ms", 5_000, "default.api.timeout.ms", 10_000,
                "metadata.recovery.strategy", "none"))) {
            for (NewTopic t : topics)
                try { admin.createTopics(List.of(t)).all().get(); }
                catch (ExecutionException e) { if (!(e.getCause() instanceof TopicExistsException)) throw e; }
        }
    }
}
