package com.jkbootup.payment.service;

import com.jkbootup.payment.PaymentProperties;
import com.jkbootup.payment.store.PaymentStore;
import com.jkbootup.payment.store.PaymentStore.OutboxRow;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves events from the outbox table to Kafka, in order, at least once. A row is deleted after Kafka has it; dying between the two sends the event
 * again, so consumers drop repeats by event id. When Kafka is away the rows wait, and payments do not notice.
 */
@Service
public class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private final PaymentStore store;
    private final TransactionTemplate tx;
    private final PaymentProperties.Outbox props;
    private final MeterRegistry meters;
    private volatile Producer<String, String> producer;

    public OutboxRelay(PaymentStore store, TransactionTemplate tx, PaymentProperties props, MeterRegistry meters) {
        this.store = store; this.tx = tx; this.props = props.outbox(); this.meters = meters;
    }

    @Scheduled(fixedDelayString = "${payment.outbox.interval}")
    void tick() {
        if (!props.enabled()) return;
        try {
            while (once() == props.batch()) { }
        } catch (Exception e) {
            meters.counter("payment.outbox.failures").increment();
            log.warn("events wait in the outbox: {}", e.toString());
        }
    }

    /** One batch; returns how many events went out. */
    public int once() {
        Integer sent = tx.execute(_ -> {
            if (!store.becomeRelay()) return 0;
            List<OutboxRow> rows = store.outbox(props.batch());
            if (rows.isEmpty()) return 0;
            send(rows);
            store.deleteOutbox(rows.stream().map(OutboxRow::id).toList());
            return rows.size();
        });
        if (sent > 0) meters.counter("payment.outbox.sent").increment(sent);
        return sent;
    }

    private void send(List<OutboxRow> rows) {
        Producer<String, String> p = producer();
        List<Future<?>> acks = new ArrayList<>(rows.size());
        for (OutboxRow r : rows) {
            ProducerRecord<String, String> record = new ProducerRecord<>(props.topic(), r.key(), r.payload());
            record.headers().add("event-id", r.eventId().toString().getBytes(StandardCharsets.UTF_8));
            record.headers().add("type", r.type().getBytes(StandardCharsets.UTF_8));
            // Grows with every event of a payment. A consumer that keeps the last one it saw can also ignore an old event that comes again after a newer one.
            record.headers().add("sequence", Long.toString(r.id()).getBytes(StandardCharsets.UTF_8));
            Future<?> ack = p.send(record);
            acks.add(ack);
            // Without a broker every send blocks for max.block.ms and then fails. Stop at the first one: 500 rows would hold this transaction for 25 minutes.
            if (ack.isDone()) await(ack);
        }
        p.flush();
        for (Future<?> f : acks) await(f);
    }

    private static void await(Future<?> ack) {
        try {
            ack.get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (Exception e) {
            throw new IllegalStateException("Kafka did not take the batch", e);
        }
    }

    /** Created on first use: a broker that is down must not keep the service from starting. */
    private synchronized Producer<String, String> producer() {
        if (producer == null) {
            producer = new KafkaProducer<>(Map.of("bootstrap.servers", props.bootstrapServers(), "acks", "all", "enable.idempotence", "true", "linger.ms", "5",
                    "compression.type", "none", "max.block.ms", "3000", "request.timeout.ms", "3000", "delivery.timeout.ms", "6000", "buffer.memory", "8388608"),
                    new StringSerializer(), new StringSerializer());
        }
        return producer;
    }

    @PreDestroy void close() { if (producer != null) producer.close(Duration.ofSeconds(5)); }
}
