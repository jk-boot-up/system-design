package com.jkbootup.kvstore.node;

import com.jkbootup.kvstore.core.Node;
import com.jkbootup.kvstore.core.Peer;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Background chores: hand held-back writes to nodes that came back, and drop expired values. */
@Component
class Maintenance {
    private static final Logger log = LoggerFactory.getLogger(Maintenance.class);
    private final Node node;
    private final Map<String, Peer> peers;
    private final MeterRegistry metrics;

    Maintenance(Node node, Map<String, Peer> peers, MeterRegistry metrics) {
        this.node = node;
        this.peers = peers;
        this.metrics = metrics;
        metrics.gauge("kv.hints.pending", node.hints(), h -> h.size());
        metrics.gauge("kv.keys", node.store(), s -> s.keyCount());
    }

    @Scheduled(fixedDelayString = "${kv.hint-delivery-interval:PT2S}")
    void deliverHints() {
        int delivered = node.hints().deliver(peers::get);
        if (delivered > 0) {
            metrics.counter("kv.hints.delivered").increment(delivered);
            log.info("delivered {} hinted writes", delivered);
        }
    }

    @Scheduled(fixedDelayString = "${kv.purge-interval:PT30S}")
    void purgeExpired() {
        int removed = node.store().purgeExpired();
        if (removed > 0) metrics.counter("kv.expired.purged").increment(removed);
    }
}
