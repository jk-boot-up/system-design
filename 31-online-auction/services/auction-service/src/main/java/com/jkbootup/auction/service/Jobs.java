package com.jkbootup.auction.service;

import com.jkbootup.auction.live.LiveHub;
import com.jkbootup.auction.store.AuctionStore;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** The clockwork. Every node runs all of it; SKIP LOCKED and leases keep the nodes out of each other's way, so there is no leader to elect. */
public final class Jobs {
    private Jobs() { }

    @Component
    @ConditionalOnProperty(name = "auction.jobs-enabled", matchIfMissing = true)
    static class Clockwork {
        private final Endings endings;
        private final OutboxRelay relay;
        private final LiveHub hub;
        private final AuctionStore store;

        Clockwork(Endings endings, OutboxRelay relay, LiveHub hub, AuctionStore store) {
            this.endings = endings;
            this.relay = relay;
            this.hub = hub;
            this.store = store;
        }

        @Scheduled(fixedDelayString = "${auction.close-interval:200ms}")
        void close() { while (endings.closeDue(50).size() == 50) { /* many auctions end at the full hour: go on at once */ } }

        @Scheduled(fixedDelayString = "${auction.relay-interval:250ms}")
        void settlements() { while (relay.relaySettlements(50) == 50) { } }

        @Scheduled(fixedDelayString = "${auction.relay-interval:250ms}")
        void notices() { while (relay.relayNotices(200) == 200) { } }

        @Scheduled(fixedDelayString = "5s")
        void measure() { relay.measure(); }

        /** Heals lost live messages, and carries the live view alone while Redis is away: one query for all watched auctions. */
        @Scheduled(fixedDelayString = "${auction.refresh-interval:2s}")
        void refresh() {
            var watched = hub.watched();
            if (!watched.isEmpty()) store.views(watched).forEach(hub::offer);
        }
    }

    /** Open streams would keep a stopping node waiting, so they end as soon as the stop begins. */
    @Component
    static class LiveStreams {
        private final LiveHub hub;

        LiveStreams(LiveHub hub, MeterRegistry metrics) {
            this.hub = hub;
            Gauge.builder("auction.live.viewers", hub, LiveHub::viewers).register(metrics);
        }

        @EventListener(ContextClosedEvent.class)
        void stop() { hub.drain(); }
    }
}
