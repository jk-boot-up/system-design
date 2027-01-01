package com.jkbootup.cache.client;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Many callers, one execution. The caller that arrives when nothing is running does the work; callers that arrive before it is done
 * wait for the same result, also when that result is an exception. Later callers start a new execution: nothing is remembered.
 */
public final class SingleFlight<K, V> {
    private final ConcurrentHashMap<K, CompletableFuture<V>> running = new ConcurrentHashMap<>();

    public record Outcome<V>(V value, boolean shared) {
    }

    public Outcome<V> run(K key, Supplier<V> work) {
        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> other = running.putIfAbsent(key, mine);
        if (other != null) {
            try {
                return new Outcome<>(other.join(), true);
            } catch (CompletionException e) {
                if (e.getCause() instanceof RuntimeException r) throw r;
                throw e;
            }
        }
        try {
            V value = work.get();
            mine.complete(value);
            return new Outcome<>(value, false);
        } catch (Throwable t) {
            mine.completeExceptionally(t);
            throw t;
        } finally {
            running.remove(key, mine);
        }
    }

    /** Callers from now on start their own execution; those that already wait still get the old one. */
    public void forget(K key) {
        running.remove(key);
    }
}
