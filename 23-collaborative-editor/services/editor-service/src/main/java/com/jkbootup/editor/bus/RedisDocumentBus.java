package com.jkbootup.editor.bus;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import io.lettuce.core.api.StatefulRedisConnection;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Redis publish and subscribe, one channel for each open document, so a server hears only about documents that somebody has open there. The client
 * library connects again and subscribes again by itself. No call here waits for Redis: a server without it still serves everybody, only slower
 * between servers.
 */
public final class RedisDocumentBus implements DocumentBus, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(RedisDocumentBus.class);
    private static final String PREFIX = "editor:";

    private final RedisClient client;
    private final MeterRegistry metrics;
    private final Set<UUID> wanted = ConcurrentHashMap.newKeySet();
    private volatile BiConsumer<UUID, String> listener = (d, m) -> { };
    private volatile StatefulRedisPubSubConnection<String, String> in;
    private volatile StatefulRedisConnection<String, String> out;
    private volatile boolean closed;

    public RedisDocumentBus(String host, int port, MeterRegistry metrics) {
        this.metrics = metrics;
        client = RedisClient.create(RedisURI.builder().withHost(host).withPort(port).withTimeout(Duration.ofSeconds(1)).build());
        client.setOptions(ClientOptions.builder().disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS).build());
        metrics.gauge("editor.bus.connected", this, b -> b.in != null && b.in.isOpen() ? 1 : 0);
        Thread.ofVirtual().name("bus-connect").start(this::connect);
    }

    /** Only until the first connection stands; from then on the library looks after it. */
    private void connect() {
        while (!closed) {
            try {
                var pubSub = client.connectPubSub();
                pubSub.addListener(new RedisPubSubAdapter<>() {
                    @Override
                    public void message(String channel, String message) {
                        listener.accept(UUID.fromString(channel.substring(PREFIX.length())), message);
                    }
                });
                out = client.connect();
                in = pubSub;
                wanted.forEach(this::send);
                log.info("connected to the message bus");
                return;
            } catch (RuntimeException e) {
                log.warn("the message bus cannot be reached, trying again: {}", e.getMessage());
                try {
                    Thread.sleep(1_000);
                } catch (InterruptedException stop) {
                    return;
                }
            }
        }
    }

    private void send(UUID document) {
        var c = in;
        if (c != null) c.async().subscribe(PREFIX + document).exceptionally(this::failed);
    }

    private Void failed(Throwable e) {
        metrics.counter("editor.bus.failures").increment();
        return null;
    }

    @Override
    public void publish(UUID document, String message) {
        var c = out;
        if (c == null) {
            failed(null);
            return;
        }
        c.async().publish(PREFIX + document, message).exceptionally(e -> {
            failed(e);
            return null;
        });
    }

    @Override
    public void subscribe(UUID document) {
        wanted.add(document);
        send(document);
    }

    @Override
    public void unsubscribe(UUID document) {
        wanted.remove(document);
        var c = in;
        if (c != null) c.async().unsubscribe(PREFIX + document).exceptionally(this::failed);
    }

    @Override
    public void onMessage(BiConsumer<UUID, String> listener) {
        this.listener = listener;
    }

    /** Repairs a subscription that was asked for while the connection was down. Subscribing twice is harmless. */
    public void refresh() {
        wanted.forEach(this::send);
    }

    @Override
    public void close() {
        closed = true;
        client.shutdown(Duration.ZERO, Duration.ofSeconds(1));
    }
}
