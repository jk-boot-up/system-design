package com.jkbootup.adclicks.aggregator.stream;

import com.jkbootup.adclicks.aggregator.Settings;
import com.jkbootup.adclicks.aggregator.core.SplitTable;
import com.jkbootup.adclicks.aggregator.core.SplitTable.AdSplit;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import org.apache.kafka.clients.consumer.CloseOptions;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The compacted topic with the split decisions: workers write it, workers and collectors read all of it. */
final class SplitLog implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(SplitLog.class);
    private static final TopicPartition TOPIC = new TopicPartition(Settings.SPLITS, 0);

    private final KafkaConsumer<String, byte[]> consumer;
    private final KafkaProducer<String, byte[]> producer;
    private final SplitTable table = new SplitTable();

    SplitLog(Settings s) {
        Properties c = s.consumer(s.workerName() + "-splits");
        consumer = new KafkaConsumer<>(c, new StringDeserializer(), new ByteArrayDeserializer());
        consumer.assign(List.of(TOPIC));
        consumer.seekToBeginning(List.of(TOPIC));
        Properties p = new Properties();
        p.put("bootstrap.servers", s.bootstrap());
        p.put("acks", "all");
        p.put("delivery.timeout.ms", "10000");
        p.put("request.timeout.ms", "5000");
        p.put("max.block.ms", "2000");
        producer = new KafkaProducer<>(p, new StringSerializer(), new ByteArraySerializer());
    }

    /**
     * Reads to the end of the topic. A half-read table would be worse than none: a decision made from it would replace the history of an ad
     * with a shorter one.
     *
     * @return null when the end could not be reached; then nothing is decided this time
     */
    SplitTable refresh() {
        try {
            long end = consumer.endOffsets(List.of(TOPIC), Duration.ofSeconds(3)).get(TOPIC);
            long giveUp = System.nanoTime() + 5_000_000_000L;
            while (consumer.position(TOPIC, Duration.ofSeconds(3)) < end) {
                if (System.nanoTime() > giveUp) return null;
                for (ConsumerRecord<String, byte[]> r : consumer.poll(Duration.ofMillis(100))) {
                    if (r.value() != null) table.put(ClickCodec.JSON.readValue(r.value(), AdSplit.class));
                }
            }
            return table;
        } catch (TimeoutException e) {
            log.warn("the split decisions cannot be read: {}", e.getMessage());
            return null;
        }
    }

    /** Losing a decision is harmless: the ad is still hot ten seconds later and the decision is made again. */
    void publish(AdSplit split) {
        table.put(split);
        producer.send(new ProducerRecord<>(Settings.SPLITS, 0, split.adId(), ClickCodec.JSON.writeValueAsBytes(split)), (_, e) -> {
            if (e != null) log.warn("split decision for {} was not published: {}", split.adId(), e.toString());
        });
        log.info("ad {} uses {} partition(s) for impressions from {}", split.adId(), split.newest(), split.versions().getLast().from());
    }

    @Override
    public void close() {
        producer.close(Duration.ofSeconds(2));
        consumer.close(CloseOptions.timeout(Duration.ofSeconds(2)));
    }
}
