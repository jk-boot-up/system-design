package com.jkbootup.adclicks.collector.kafka;

import com.jkbootup.adclicks.collector.CollectorProperties;
import com.jkbootup.adclicks.collector.core.ClickEvent;
import com.jkbootup.adclicks.collector.core.Routing;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Writes clicks to the raw log, and to the disk when the log cannot be reached. */
@Component
public class ClickLog {
    private static final Logger log = LoggerFactory.getLogger(ClickLog.class);
    public static final String TOPIC = "clicks.raw";

    private final CollectorProperties settings;
    private final SplitReader splits;
    private final JsonMapper json;
    private final KafkaProducer<String, byte[]> producer;
    private final SpillFile spill;
    private final Counter written, failed, spilled;

    public ClickLog(CollectorProperties settings, SplitReader splits, JsonMapper json, MeterRegistry metrics) {
        this.settings = settings;
        this.splits = splits;
        this.json = json;
        Properties p = new Properties();
        p.put("bootstrap.servers", settings.bootstrap());
        p.put("acks", "all");                       // a click is money: it is accepted when every in-sync replica has it
        p.put("enable.idempotence", "true");        // the producer's own retries write a record once
        p.put("linger.ms", "5");                    // five milliseconds more latency for about ten times larger batches
        p.put("batch.size", "65536");
        p.put("compression.type", "zstd");
        p.put("delivery.timeout.ms", String.valueOf(settings.deliveryTimeout().toMillis()));
        p.put("request.timeout.ms", String.valueOf(Math.max(500, settings.deliveryTimeout().toMillis() - 1_000)));
        p.put("max.block.ms", "500");               // a full buffer must not hold up the people who click
        producer = new KafkaProducer<>(p, new StringSerializer(), new ByteArraySerializer());
        spill = new SpillFile(settings.spillDir());
        written = metrics.counter("clicks_written");
        failed = metrics.counter("clicks_write_failed");
        spilled = metrics.counter("clicks_spilled");
        metrics.gauge("clicks_waiting_on_disk", spill, SpillFile::waiting);
    }

    /** Completes when the click is safe in Kafka, and fails when it is not. For callers who can try again. */
    public CompletableFuture<Void> write(ClickEvent e) {
        return write(e, json.writeValueAsBytes(e));
    }

    /** Completes when the click is safe in Kafka or on the disk. For callers who cannot try again. */
    public CompletableFuture<Void> writeOrKeep(ClickEvent e) {
        byte[] value = json.writeValueAsBytes(e);
        return write(e, value).exceptionally(_ -> {
            spill.add(value);
            spilled.increment();
            return null;
        });
    }

    private CompletableFuture<Void> write(ClickEvent e, byte[] value) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        int partition = Routing.partition(e.adId(), e.device(), splits.table().splits(e.adId(), e.issuedAt()), settings.partitions());
        try {
            producer.send(new ProducerRecord<>(TOPIC, partition, e.receivedAt(), e.adId(), value), (_, error) -> {
                if (error == null) {
                    written.increment();
                    done.complete(null);
                } else {
                    failed.increment();
                    done.completeExceptionally(error);
                }
            });
        } catch (RuntimeException error) {
            failed.increment();
            done.completeExceptionally(error);
        }
        return done;
    }

    @Scheduled(fixedDelay = 2_000)
    void sendWaiting() {
        if (spill.waiting() == 0) return;
        long before = spill.waiting();
        spill.drain(batch -> {
            List<CompletableFuture<Void>> all = new ArrayList<>();
            for (byte[] line : batch) all.add(write(json.readValue(line, ClickEvent.class), line));
            try {
                CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).get(settings.deliveryTimeout().toMillis() + 1_000, TimeUnit.MILLISECONDS);
                return true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (Exception e) {
                return false;
            }
        });
        log.info("clicks waiting on the disk: {} before, {} now", before, spill.waiting());
    }

    @PreDestroy
    void close() {
        producer.close(Duration.ofSeconds(10));     // sends what is in the buffer; what fails is spilled by the callbacks
    }
}
