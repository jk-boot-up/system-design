package com.jkbootup.auction.live;

import com.jkbootup.auction.core.AuctionView;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Redis publish/subscribe, one channel per auction, so a node hears only about auctions that its own viewers watch.
 *
 * <p>Redis may be away at any time, also at start-up. Connecting happens in the background; while there is no connection,
 * messages are dropped and the periodic re-read of the database keeps viewers up to date.
 */
public final class RedisLiveBus implements LiveBus {
    private static final Logger log = LoggerFactory.getLogger(RedisLiveBus.class);
    private static final String PREFIX = "auction:live:";

    private final RedisClient client;
    private final JsonMapper json;
    private final Set<Long> wanted = ConcurrentHashMap.newKeySet();
    private volatile Consumer<AuctionView> receiver = v -> { };
    private volatile StatefulRedisConnection<String, String> out;
    private volatile StatefulRedisPubSubConnection<String, String> in;
    private volatile boolean closed;

    public RedisLiveBus(String uri, JsonMapper json) {
        this.json = json;
        RedisURI target = RedisURI.create(uri);
        target.setTimeout(Duration.ofMillis(500));
        client = RedisClient.create(target);
        client.setOptions(ClientOptions.builder()
            .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)      // drop, do not pile up in memory
            .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofSeconds(1)).build()).build());
        Thread.ofVirtual().name("redis-connect").start(this::connect);
    }

    private void connect() {
        boolean told = false;
        while (!closed) {
            try {
                var pubSub = client.connectPubSub();
                pubSub.addListener(new RedisPubSubAdapter<>() {
                    @Override public void message(String channel, String message) { received(message); }
                });
                out = client.connect();
                in = pubSub;                                            // from here on Lettuce reconnects and subscribes again by itself
                wanted.forEach(this::subscribe);
                log.info("live bus connected");
                return;
            } catch (RuntimeException e) {
                if (!told) log.warn("live bus not reachable, viewers are served by the periodic re-read: {}", e.toString());
                told = true;
                try { Thread.sleep(2000); } catch (InterruptedException stop) { return; }
            }
        }
    }

    private void received(String message) {
        try {
            receiver.accept(json.readValue(message, AuctionView.class));
        } catch (RuntimeException e) {
            log.warn("unreadable live message ignored: {}", e.toString());
        }
    }

    @Override public void onMessage(Consumer<AuctionView> r) { receiver = r; }

    @Override public void publish(AuctionView view) {
        var connection = out;
        if (connection == null) return;
        try {
            connection.async().publish(PREFIX + view.id(), json.writeValueAsString(view));
        } catch (RuntimeException e) {
            log.debug("live message dropped: {}", e.toString());
        }
    }

    @Override public void subscribe(long auctionId) {
        wanted.add(auctionId);
        var connection = in;
        if (connection == null) return;
        try { connection.async().subscribe(PREFIX + auctionId); } catch (RuntimeException e) { log.debug("subscribe later: {}", e.toString()); }
    }

    @Override public void unsubscribe(long auctionId) {
        wanted.remove(auctionId);
        var connection = in;
        if (connection == null) return;
        try { connection.async().unsubscribe(PREFIX + auctionId); } catch (RuntimeException e) { log.debug("unsubscribe failed: {}", e.toString()); }
    }

    @Override public void close() {
        closed = true;
        client.shutdown(Duration.ZERO, Duration.ofSeconds(1));
    }
}
