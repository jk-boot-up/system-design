package com.jkbootup.cache.catalog;

import com.jkbootup.cache.client.CacheUnavailableException;
import com.jkbootup.cache.client.LoadingCache;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes every changed key once more, two seconds after the change. That repairs all cases in which the delete right after the commit
 * was not enough: this process died in between, the owner or the copy was down, or the key changed its owner at that very moment. The
 * price is at most one more miss per write.
 */
@Component
class InvalidationRelay {
    private final ProductStore store;
    private final LoadingCache cache;
    private final TransactionTemplate transaction;

    InvalidationRelay(ProductStore store, LoadingCache cache, TransactionTemplate transaction, MeterRegistry registry) {
        this.store = store;
        this.cache = cache;
        this.transaction = transaction;
        Gauge.builder("catalog.invalidations.pending", store, ProductStore::pendingInvalidations).register(registry);
    }

    @Scheduled(fixedDelay = 500)
    void run() {
        transaction.executeWithoutResult(t -> {
            for (ProductStore.Due due : store.takeDue(100))
                try {
                    cache.invalidate(due.cacheKey());
                    store.done(due.id());
                } catch (CacheUnavailableException e) {
                    store.retryLater(due.id());
                }
        });
    }
}
