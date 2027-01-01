package com.jkbootup.cache.catalog;

import com.jkbootup.cache.client.CacheUnavailableException;
import com.jkbootup.cache.client.LoadingCache;
import com.jkbootup.cache.client.Protection;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Reads through the cache, writes to the database and then takes the old copy out of the cache. */
@Service
class ProductService {
    private static final Logger log = LoggerFactory.getLogger(ProductService.class);

    record Read(byte[] json, LoadingCache.Source source) {
    }

    private final ProductStore store;
    private final LoadingCache cache;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;
    private final CatalogProperties properties;

    ProductService(ProductStore store, LoadingCache cache, TransactionTemplate transaction, ObjectMapper json, CatalogProperties properties) {
        this.store = store;
        this.cache = cache;
        this.transaction = transaction;
        this.json = json;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    void seed() {
        if (properties.seedProducts() > 0) store.seed(properties.seedProducts());
    }

    /** The format is part of the key: a new version of this service with other fields never reads what an old one wrote. */
    static String key(long id) {
        return "product:v1:" + id;
    }

    /** The finished JSON is what we cache, so a hit is passed on without being taken apart. The value is null when there is no such product. */
    Read read(long id, Protection protection) {
        LoadingCache.Result r = cache.get(key(id), k -> store.find(id).map(json::writeValueAsBytes).orElse(null), protection);
        return new Read(r.value(), r.source());
    }

    /** The version after the change; empty when there is no such product. */
    Optional<Long> update(long id, String name, long priceCents) {
        Optional<Long> changed = transaction.execute(t -> {
            Optional<Long> v = store.update(id, name, priceCents);
            if (v.isPresent()) store.rememberInvalidation(key(id), properties.secondDeleteAfter());
            return v;
        });
        if (changed.isEmpty()) return store.version(id);
        try {
            cache.invalidate(key(id));              // now, so that the next reader sees the change
        } catch (CacheUnavailableException e) {
            log.warn("the cache did not confirm the delete of {}; the relay repeats it: {}", key(id), e.getMessage());
        }
        return changed;
    }
}
