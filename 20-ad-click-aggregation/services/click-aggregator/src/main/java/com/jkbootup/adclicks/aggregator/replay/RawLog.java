package com.jkbootup.adclicks.aggregator.replay;

import com.jkbootup.adclicks.aggregator.Settings;
import com.jkbootup.adclicks.aggregator.core.Click;
import com.jkbootup.adclicks.aggregator.stream.ClickCodec;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;

/** Reads a fixed part of the raw log, one partition after the other, so that two readings give the same records in the same order. */
final class RawLog implements AutoCloseable {
    private final KafkaConsumer<byte[], byte[]> consumer;
    private final List<TopicPartition> partitions;
    private final Map<TopicPartition, Long> starts = new HashMap<>();
    private final Map<TopicPartition, Long> ends;
    private final long receivedUntil;

    /**
     * @param from          a click cannot be received before it happened, so nothing older than this can belong to the range
     * @param receivedUntil clicks that arrive later than this are given up
     */
    RawLog(Settings s, long from, long receivedUntil) {
        this.receivedUntil = receivedUntil;
        Properties p = s.consumer("replay");
        p.put("fetch.max.bytes", "8388608");
        p.put("max.poll.records", "5000");
        consumer = new KafkaConsumer<>(p, new ByteArrayDeserializer(), new ByteArrayDeserializer());
        partitions = IntStream.range(0, s.partitions()).mapToObj(i -> new TopicPartition(Settings.RAW, i)).toList();
        Map<TopicPartition, Long> times = new HashMap<>();
        partitions.forEach(tp -> times.put(tp, from));
        ends = consumer.endOffsets(partitions);
        var beginnings = consumer.beginningOffsets(partitions);
        consumer.offsetsForTimes(times).forEach((tp, found) -> {
            long start = found == null ? ends.get(tp) : found.offset();
            if (start == beginnings.get(tp) && start > 0) {
                throw new IllegalStateException(tp + " no longer holds all clicks since the start of the range; a replay would count too few");
            }
            starts.put(tp, start);
        });
    }

    long forEach(Consumer<Click> action) {
        long read = 0;
        for (TopicPartition tp : partitions) {
            long end = ends.get(tp);
            consumer.assign(List.of(tp));
            consumer.seek(tp, starts.get(tp));
            long lastProgress = System.nanoTime();
            reading:
            while (consumer.position(tp) < end) {
                var records = consumer.poll(Duration.ofSeconds(1));
                if (!records.isEmpty()) lastProgress = System.nanoTime();
                else if (System.nanoTime() - lastProgress > 60_000_000_000L) throw new IllegalStateException("no answer from Kafka for a minute");
                for (ConsumerRecord<byte[], byte[]> r : records) {
                    if (r.offset() >= end || r.timestamp() > receivedUntil) break reading;
                    read++;
                    Click c;
                    try {
                        c = ClickCodec.read(r.value());
                    } catch (RuntimeException e) {
                        continue;      // the stream has put it into poison_record already
                    }
                    action.accept(c);
                }
            }
        }
        return read;
    }

    @Override
    public void close() {
        consumer.close();
    }
}
