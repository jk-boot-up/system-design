package com.jkbootup.cache.node;

import com.jkbootup.cache.client.NodeConnection;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Connections to the other nodes: one for cluster messages and one for data, so that a long queue of copies can never delay the ping
 * that proves this node is alive.
 */
final class PeerLinks implements AutoCloseable {
    private static final Duration CONNECT_TIMEOUT = Duration.ofMillis(300);
    private static final long RETRY_MILLIS = 200;

    private static final class Link {
        NodeConnection connection;
        long retryAt;
    }

    private final String password;
    private final Map<String, Link> links = new ConcurrentHashMap<>();

    PeerLinks(String password) {
        this.password = password;
    }

    CompletableFuture<Object> send(String channel, String host, int port, byte[]... command) {
        try {
            return connection(channel, host, port).send(command);
        } catch (IOException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private NodeConnection connection(String channel, String host, int port) throws IOException {
        Link link = links.computeIfAbsent(channel + " " + host + ":" + port, k -> new Link());
        synchronized (link) {
            if (link.connection != null && !link.connection.isClosed()) return link.connection;
            long now = System.nanoTime() / 1_000_000;
            if (link.retryAt != 0 && now < link.retryAt) throw new IOException("not connected, next try soon");
            try {
                return link.connection = new NodeConnection(host, port, password, CONNECT_TIMEOUT);
            } catch (IOException e) {
                link.retryAt = System.nanoTime() / 1_000_000 + RETRY_MILLIS;
                throw e;
            }
        }
    }

    @Override
    public void close() {
        links.values().forEach(l -> {
            synchronized (l) {
                if (l.connection != null) l.connection.close();
            }
        });
    }
}
