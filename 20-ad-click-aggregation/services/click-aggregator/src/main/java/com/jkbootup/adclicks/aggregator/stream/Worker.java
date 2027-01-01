package com.jkbootup.adclicks.aggregator.stream;

import com.jkbootup.adclicks.aggregator.Settings;
import com.jkbootup.adclicks.aggregator.core.Checkpoint;
import com.jkbootup.adclicks.aggregator.core.Click;
import com.jkbootup.adclicks.aggregator.core.CountMinSketch;
import com.jkbootup.adclicks.aggregator.core.HotAds;
import com.jkbootup.adclicks.aggregator.core.PartitionAggregator;
import com.jkbootup.adclicks.aggregator.core.SplitPlanner;
import com.jkbootup.adclicks.aggregator.core.SplitTable;
import com.jkbootup.adclicks.aggregator.core.Verdict;
import com.jkbootup.adclicks.aggregator.store.CheckpointStore.Progress;
import com.jkbootup.adclicks.aggregator.store.Checkpoints;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.apache.kafka.clients.consumer.CloseOptions;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.CooperativeStickyAssignor;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the raw log and keeps the counts. One thread does everything: poll, decide, save. The Kafka group is used only to share the
 * partitions among the workers; the position in the log is in PostgreSQL, next to the counts.
 *
 * <p>When anything is unclear (another owner, a broken session) the worker does not try to repair its memory. It ends, and a new one starts
 * from the last checkpoint. That is always correct, so it is the only recovery path there is.
 */
public final class Worker implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(Worker.class);

    private static final class Owned {
        final PartitionAggregator counts;
        long position, lastRecordAt, savedWatermark;

        Owned(PartitionAggregator counts, long position, long now) {
            this.counts = counts;
            this.position = position;
            this.lastRecordAt = now;
            this.savedWatermark = counts.watermark();
        }

        boolean warmingUp() {
            return position < counts.nextOffset();
        }
    }

    private final Settings settings;
    private final Checkpoints store;
    private final LongSupplier clock;
    private final KafkaConsumer<byte[], byte[]> consumer;
    private final SplitLog splits;
    private final SplitPlanner planner;
    private final Map<Integer, Owned> owned = new TreeMap<>();
    private final Map<Integer, Checkpoint> unsaved = new HashMap<>();
    private final Counter[] verdicts = new Counter[Verdict.values().length];
    private final Counter reread, poison, saveFailures;
    private final Timer saveTime;
    private final Map<Integer, HotAds> hotForAdmin = new ConcurrentHashMap<>();
    private final Map<Integer, Long> watermarks = new ConcurrentHashMap<>();
    private volatile boolean running = true;
    private volatile long lastLoop;
    private long lastFlush, lastQuietCheck, retryAt;

    public Worker(Settings settings, Checkpoints store, MeterRegistry metrics, LongSupplier clock) {
        this.settings = settings;
        this.store = store;
        this.clock = clock;
        Properties p = settings.consumer(settings.workerName());
        p.put("group.id", Settings.GROUP);
        p.put("partition.assignment.strategy", CooperativeStickyAssignor.class.getName());   // a new worker does not stop the others
        p.put("session.timeout.ms", "10000");
        p.put("heartbeat.interval.ms", "3000");
        p.put("max.poll.records", "5000");
        p.put("fetch.max.bytes", "8388608");
        consumer = new KafkaConsumer<>(p, new ByteArrayDeserializer(), new ByteArrayDeserializer());
        splits = new SplitLog(settings);
        planner = new SplitPlanner(settings.clicksPerPartition(), settings.partitions(), settings.splitLeadMs(), settings.rules().memoryMs());
        for (Verdict v : Verdict.values()) verdicts[v.ordinal()] = metrics.counter("clicks_judged", "verdict", v.name());
        reread = metrics.counter("clicks_reread");
        poison = metrics.counter("clicks_unreadable");
        saveFailures = metrics.counter("checkpoint_failures");
        saveTime = Timer.builder("checkpoint").publishPercentiles(0.5, 0.95, 0.99).register(metrics);
        metrics.gauge("watermark_age_seconds", this, Worker::watermarkAge);
        metrics.gauge("partitions_owned", this, w -> w.hotForAdmin.size());
        lastLoop = lastFlush = lastQuietCheck = clock.getAsLong();
    }

    public void run() throws SQLException {
        consumer.subscribe(List.of(Settings.RAW), new Assignment());
        try {
            while (running) {
                ConsumerRecords<byte[], byte[]> records = consumer.poll(Duration.ofMillis(100));
                long now = lastLoop = clock.getAsLong();
                for (TopicPartition tp : records.partitions()) handle(owned.get(tp.partition()), records.records(tp), now);
                splitHotAds(now);
                checkQuiet(now);
                flushIfDue(now);
            }
            if (unsaved.isEmpty()) drain();
            saveAll();
        } catch (WakeupException e) {
            if (running) throw e;
        }
    }

    private void handle(Owned o, List<ConsumerRecord<byte[], byte[]>> records, long now) {
        if (o == null) return;
        int[] seen = new int[verdicts.length];
        int again = 0;
        for (ConsumerRecord<byte[], byte[]> r : records) {
            Click click;
            try {
                click = ClickCodec.read(r.value());
            } catch (RuntimeException e) {
                o.counts.acceptPoison(r.offset(), e.getClass().getSimpleName() + ": " + e.getMessage(), r.value() == null ? new byte[0] : r.value());
                poison.increment();
                continue;
            }
            Verdict v = o.counts.accept(r.offset(), click);
            if (v == null) again++;
            else seen[v.ordinal()]++;
        }
        o.position = records.getLast().offset() + 1;
        o.lastRecordAt = now;
        for (int i = 0; i < seen.length; i++) if (seen[i] > 0) verdicts[i].increment(seen[i]);
        if (again > 0) reread.increment(again);
    }

    private void splitHotAds(long now) {
        for (var e : owned.entrySet()) {
            List<HotAds.Load> loads = e.getValue().counts.hotAds().takeCompleted();
            if (loads == null || e.getValue().warmingUp()) continue;
            SplitTable table = splits.refresh();
            if (table == null) return;
            planner.plan(e.getKey(), loads, table, now).forEach(splits::publish);
        }
    }

    /**
     * Moves the watermark of partitions without traffic. "Nothing arrived" and "Kafka cannot be reached" look the same to a poll, so the
     * broker is asked for the end of the log: only an answer that matches our position proves that the partition is quiet.
     */
    private void checkQuiet(long now) {
        if (now - lastQuietCheck < settings.quietMs() || !unsaved.isEmpty()) return;
        lastQuietCheck = now;
        List<TopicPartition> quiet = new ArrayList<>();
        owned.forEach((p, o) -> {
            if (now - o.lastRecordAt >= settings.quietMs() && !o.warmingUp()) quiet.add(new TopicPartition(Settings.RAW, p));
        });
        if (quiet.isEmpty()) return;
        try {
            consumer.endOffsets(quiet, Duration.ofSeconds(2)).forEach((tp, end) -> {
                Owned o = owned.get(tp.partition());
                if (o.position >= end) o.counts.idle(now, settings.quietMs());
            });
        } catch (org.apache.kafka.common.errors.TimeoutException e) {
            log.warn("the end of the log is not known, so quiet partitions keep their watermark");
        }
    }

    private void flushIfDue(long now) {
        if (!unsaved.isEmpty()) {
            if (now < retryAt) return;
        } else {
            int rows = owned.values().stream().mapToInt(o -> o.counts.pendingRows()).sum();
            if (now - lastFlush < settings.flushMs() && rows < settings.flushRows()) return;
            drain();
        }
        lastFlush = now;
        try {
            saveAll();
            consumer.resume(consumer.paused());
        } catch (SQLException e) {
            // The counts stay in memory and nothing more is read, so memory does not grow. Polling goes on: that keeps us in the group.
            saveFailures.increment();
            retryAt = now + 1_000;
            consumer.pause(consumer.assignment());
            log.warn("checkpoint failed, reading is paused: {}", e.getMessage());
        }
    }

    private void drain() {
        owned.forEach((p, o) -> {
            Checkpoint c = o.counts.drain();
            if (c.nextOffset() != c.expectedOffset() || c.watermark() != o.savedWatermark || !c.isEmpty()) unsaved.put(p, c);
        });
    }

    private void saveAll() throws SQLException {
        for (Integer p : List.copyOf(unsaved.keySet())) save(p);
    }

    private void save(int partition) throws SQLException {
        Checkpoint c = unsaved.get(partition);
        long start = System.nanoTime();
        store.save(c);
        saveTime.record(Duration.ofNanos(System.nanoTime() - start));
        unsaved.remove(partition);
        Owned o = owned.get(partition);
        if (o != null) o.savedWatermark = c.watermark();
        watermarks.put(partition, c.watermark());
        // Only so that the usual Kafka tools can show the lag; nothing here reads it back.
        consumer.commitAsync(Map.of(new TopicPartition(Settings.RAW, partition), new OffsetAndMetadata(c.nextOffset())), (_, _) -> {});
    }

    private final class Assignment implements ConsumerRebalanceListener {
        @Override
        public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
            if (partitions.isEmpty()) return;
            Map<TopicPartition, Long> beginnings = consumer.beginningOffsets(partitions);
            for (TopicPartition tp : partitions) {
                try {
                    take(tp, beginnings.get(tp));
                } catch (SQLException e) {
                    throw new IllegalStateException("cannot take " + tp, e);
                }
            }
        }

        private void take(TopicPartition tp, long beginning) throws SQLException {
            Progress p = store.claim(tp.partition(), settings.workerName());
            boolean isNew = p.maxReceivedAt() == PartitionAggregator.NO_TIME && p.nextOffset() == 0;
            if (!isNew && p.nextOffset() < beginning) {
                throw new IllegalStateException(tp + ": records " + p.nextOffset() + " to " + beginning + " were deleted before they were counted");
            }
            long start = isNew ? beginning : p.nextOffset();
            if (!isNew && p.maxReceivedAt() != PartitionAggregator.NO_TIME) {
                var found = consumer.offsetsForTimes(Map.of(tp, p.maxReceivedAt() - settings.rules().memoryMs())).get(tp);
                if (found != null) start = Math.min(start, found.offset());
            }
            HotAds hot = new HotAds(CountMinSketch.forError(0.001, 0.01), 50);
            owned.put(tp.partition(), new Owned(new PartitionAggregator(tp.partition(), p.epoch(), p.nextOffset(), p.watermark(), p.maxReceivedAt(),
                    settings.rules(), settings.watermarkDelayMs(), hot), start, clock.getAsLong()));
            hotForAdmin.put(tp.partition(), hot);
            consumer.seek(tp, start);
            log.info("partition {} taken with epoch {}: counting from {}, reading again from {}", tp.partition(), p.epoch(), p.nextOffset(), start);
        }

        /** An orderly hand-over: save first, so that the next owner has less to do. If that fails, the next owner simply counts it again. */
        @Override
        public void onPartitionsRevoked(Collection<TopicPartition> partitions) {
            for (TopicPartition tp : partitions) {
                Owned o = owned.get(tp.partition());
                if (o == null) continue;
                try {
                    if (unsaved.containsKey(tp.partition())) save(tp.partition());
                    unsaved.put(tp.partition(), o.counts.drain());
                    save(tp.partition());
                } catch (SQLException | RuntimeException e) {
                    log.warn("partition {} was handed over without a last checkpoint: {}", tp.partition(), e.getMessage());
                }
                forget(tp);
            }
        }

        /** The group has already given the partition to somebody else. Writing now would only be refused. */
        @Override
        public void onPartitionsLost(Collection<TopicPartition> partitions) {
            partitions.forEach(this::forget);
        }

        private void forget(TopicPartition tp) {
            owned.remove(tp.partition());
            unsaved.remove(tp.partition());
            hotForAdmin.remove(tp.partition());
            watermarks.remove(tp.partition());
        }
    }

    private double watermarkAge() {
        long oldest = watermarks.values().stream().mapToLong(Long::longValue).filter(w -> w != PartitionAggregator.NO_TIME).min().orElse(clock.getAsLong());
        return (clock.getAsLong() - oldest) / 1000.0;
    }

    public List<HotAds.Load> hot() {
        return hotForAdmin.values().stream().flatMap(h -> h.lastPane().stream())
                .sorted(java.util.Comparator.comparingDouble(HotAds.Load::clicksPerSecond).reversed()).limit(20).toList();
    }

    public boolean isAlive() {
        return clock.getAsLong() - lastLoop < 60_000;
    }

    public void stop() {
        running = false;
    }

    /** Leaves the group. The partitions that are still owned are saved on the way out if the store allows it. */
    @Override
    public void close() {
        consumer.close(CloseOptions.timeout(Duration.ofSeconds(3)));
        splits.close();
    }
}
