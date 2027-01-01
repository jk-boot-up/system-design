package com.jkbootup.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.payment.PaymentProperties;
import com.jkbootup.payment.core.OperationType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.kafka.KafkaContainer;

/** Events on a real Kafka: in order, again after a crash, and waiting while the broker is away. */
@Tag("containers")
class OutboxIT extends ContainerTest {
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0").withEnv("KAFKA_HEAP_OPTS", "-Xmx256m -Xms256m");
    static {
        KAFKA.start();
        try (var admin = org.apache.kafka.clients.admin.Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new org.apache.kafka.clients.admin.NewTopic("payment.events", 6, (short) 1))).all().get(60, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    @Autowired PaymentProperties props;

    private OutboxRelay relay(String servers) {
        var o = props.outbox();
        var mine = new PaymentProperties(props.operatorKey(), props.provider(), props.webhook(), props.recovery(), new PaymentProperties.Outbox(true, o.interval(), o.batch(), o.topic(), servers), props.ledger(), props.reconciliation());
        return new OutboxRelay(store, tx, mine, new SimpleMeterRegistry());
    }

    private List<ConsumerRecord<String, String>> read(UUID payment, int wanted) {
        List<ConsumerRecord<String, String>> out = new ArrayList<>();
        try (var c = new KafkaConsumer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers(), "group.id", key(), "auto.offset.reset", "earliest"), new StringDeserializer(), new StringDeserializer())) {
            c.subscribe(List.of("payment.events"));
            long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (out.size() < wanted && System.nanoTime() < end) c.poll(Duration.ofMillis(300)).forEach(r -> { if (r.key().equals(payment.toString())) out.add(r); });
        }
        return out;
    }
    private static String header(ConsumerRecord<String, String> r, String name) { return new String(r.headers().lastHeader(name).value()); }

    @Test void theEventsOfOnePaymentArriveInOrder() {
        Shop s = shop();
        UUID id = pay(s, 1_000).payment().id();
        payments.operate(s.id(), id, OperationType.REFUND, 300L, key());
        var relay = relay(KAFKA.getBootstrapServers());
        while (relay.once() > 0) { }
        var records = read(id, 3);
        assertThat(records).extracting(r -> header(r, "type")).containsExactly("payment.authorized", "payment.captured", "payment.refunded");
        assertThat(records).extracting(ConsumerRecord::partition).containsOnly(records.getFirst().partition());
        assertThat(events(id)).as("the outbox is empty again").isEmpty();
        relay.close();
    }

    @Test void dyingAfterTheSendRepeatsTheEventsWithTheSameIds() {
        UUID id = pay(shop(), 1_000).payment().id();
        var relay = relay(KAFKA.getBootstrapServers());
        tx.executeWithoutResult(t -> { relay.once(); t.setRollbackOnly(); });    // Kafka has them, our delete is lost
        assertThat(events(id)).hasSize(2);
        while (relay.once() > 0) { }
        var records = read(id, 4);
        assertThat(records).hasSize(4);
        assertThat(records.stream().map(r -> header(r, "event-id")).distinct()).hasSize(2);
        relay.close();
    }

    @Test void whileKafkaIsAwayPaymentsGoOnAndEventsWait() {
        var broken = relay("127.0.0.1:1");
        UUID id = pay(shop(), 1_000).payment().id();
        for (int i = 0; i < 20; i++) pay(shop(), 100);                             // many rows: the relay must give up at the first, not wait for each
        long start = System.nanoTime();
        assertThatThrownBy(broken::once).isInstanceOf(IllegalStateException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(15));
        assertThat(events(id)).containsExactly("payment.authorized", "payment.captured");
        assertThat(store.outboxAgeMillis(clock.instant().plusSeconds(60))).isGreaterThanOrEqualTo(60_000);
        broken.close();
    }
}
