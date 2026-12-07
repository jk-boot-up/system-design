package com.jkbootup.urlshortener.redirect.config;

import com.jkbootup.urlshortener.redirect.clicks.AsyncClickSink;
import com.jkbootup.urlshortener.redirect.clicks.ClickSink;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;

@Configuration
class ClickConfig {
    @Bean(destroyMethod = "close")
    ClickSink clickSink(@Value("${redirect.clicks.enabled}") boolean enabled, @Value("${redirect.clicks.topic}") String topic,
                        @Value("${redirect.clicks.queue-capacity}") int capacity, KafkaTemplate<String, String> kafka,
                        MeterRegistry metrics, Clock clock) {
        if (!enabled) return new DisabledSink();
        return new AsyncClickSink((key, json) -> kafka.send(topic, key, json).get(2, java.util.concurrent.TimeUnit.SECONDS), capacity, metrics, clock);
    }

    /**
     * Declared by both the producer and the consumer (creating an existing topic is a no-op), so neither depends on broker
     * auto-creation, which is slower than the producer's 200 ms budget and would drop the first clicks. In production the platform
     * team's topic definition is authoritative; set CLICKS_REPLICAS=3 there.
     */
    @Bean
    org.apache.kafka.clients.admin.NewTopic clicksTopic(@Value("${redirect.clicks.topic}") String topic,
                                                        @Value("${redirect.clicks.partitions:6}") int partitions,
                                                        @Value("${redirect.clicks.replicas:1}") short replicas) {
        return org.springframework.kafka.config.TopicBuilder.name(topic).partitions(partitions).replicas(replicas).build();
    }

    /** Closeable no-op so the bean's destroy method exists in both modes. */
    static final class DisabledSink implements ClickSink, AutoCloseable {
        @Override public void record(String key, String userAgent) {}
        @Override public void close() {}
    }
}
