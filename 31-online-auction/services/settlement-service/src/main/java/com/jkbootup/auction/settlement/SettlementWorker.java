package com.jkbootup.auction.settlement;

import com.jkbootup.auction.settlement.PaymentProvider.Charged;
import com.jkbootup.auction.settlement.PaymentProvider.Declined;
import com.jkbootup.auction.settlement.SettlementApplication.Settings;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

/** Collects the money. The call to the provider happens outside any transaction: it may take seconds. */
@Service
class SettlementWorker {
    private static final Logger log = LoggerFactory.getLogger(SettlementWorker.class);

    private final SettlementStore store;
    private final PaymentProvider provider;
    private final Settings settings;
    private final MeterRegistry metrics;

    SettlementWorker(SettlementStore store, PaymentProvider provider, Settings settings, MeterRegistry metrics) {
        this.store = store;
        this.provider = provider;
        this.settings = settings;
        this.metrics = metrics;
    }

    int runOnce() {
        var due = store.claim(20, settings.lease());
        for (var s : due) {
            try {
                // The key names the sale, not the attempt: whatever happened to an earlier attempt, there is one charge.
                switch (provider.charge("auction-" + s.auctionId(), s.buyer(), s.amount())) {
                    case Charged c -> store.paid(s.auctionId(), c.chargeId());
                    case Declined d -> store.declined(s.auctionId(), d.reason(), settings.maxDeclines(), settings.retryWait());
                }
                metrics.counter("settlement.attempts", "result", "answered").increment();
            } catch (RuntimeException e) {
                log.warn("no clear answer for auction {}: {}", s.auctionId(), e.toString());
                metrics.counter("settlement.attempts", "result", "unclear").increment();
                store.unclear(s.auctionId(), "no clear answer from the provider");
            }
        }
        return due.size();
    }

    @Component
    @ConditionalOnProperty(name = "settlement.jobs-enabled", matchIfMissing = true)
    static class Clockwork {
        private final SettlementWorker worker;

        Clockwork(SettlementWorker worker) { this.worker = worker; }

        @Scheduled(fixedDelayString = "${settlement.interval:500ms}")
        void run() { while (worker.runOnce() == 20) { } }
    }
}
