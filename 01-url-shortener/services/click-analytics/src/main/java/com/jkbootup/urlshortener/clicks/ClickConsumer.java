package com.jkbootup.urlshortener.clicks;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Batch consumer, at-least-once: offsets are committed only after the batch is stored, so a crash between store and commit
 * recounts that batch (a slight overcount, accepted: clicks are statistics, not money). A malformed event is skipped and counted,
 * never retried forever (a poison pill must not stop the stream).
 */
@Component
class ClickConsumer {
    private static final Logger log = LoggerFactory.getLogger(ClickConsumer.class);

    private final ClickRepository repository;
    private final ObjectMapper json;
    private final MeterRegistry metrics;

    ClickConsumer(ClickRepository repository, ObjectMapper json, MeterRegistry metrics) {
        this.repository = repository;
        this.json = json;
        this.metrics = metrics;
    }

    @KafkaListener(topics = "${clicks.topic}")
    void onBatch(List<String> values) {
        List<ClickEvent> events = new ArrayList<>(values.size());
        for (String v : values) {
            try {
                ClickEvent e = json.readValue(v, ClickEvent.class);
                if (e.valid()) events.add(e); else skipped();
            } catch (RuntimeException e) {
                skipped();
                log.debug("skipping malformed click event: {}", e.toString());
            }
        }
        if (events.isEmpty()) return;
        repository.add(ClickAggregator.aggregate(events));
        metrics.counter("clicks.stored").increment(events.size());
    }

    private void skipped() {
        metrics.counter("clicks.skipped").increment();
    }
}
