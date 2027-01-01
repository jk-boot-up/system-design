package com.jkbootup.proximity.friends;

import com.jkbootup.proximity.friends.core.Geo;
import com.jkbootup.proximity.friends.core.Position;
import com.jkbootup.proximity.friends.core.SubscriptionBook;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.LettuceFutures;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Redis as the way between nodes. A channel for each person carries positions; a key for each person keeps the latest one, because a channel
 * forgets: a friend who comes online a second later would see nothing.
 */
@Component
public class Bus implements SubscriptionBook.Channel {
    /** What the hub wants to hear. Called on the network thread: must not block. */
    public interface Listener {
        void position(Position p);
        void gone(String user);
        void reload(String user);
    }

    enum Outcome { PUBLISHED, OUTDATED_SETTING, LATE }

    /** The form of a message. {@code lat} is null when the person stopped sharing. */
    record Wire(String user, Double lat, Double lng, long at, boolean approximate) {}

    private static final String CONTROL = "friends-control";

    /**
     * Store and publish as one step, so that nobody can hear a position that a later question would not find. The two checks are the reason for the
     * script: an old sharing setting is refused (-1), and so is a position older than the stored one (0), which happens when a phone has
     * changed to another node while its last message to the old node was still on the way.
     */
    private static final String PUBLISH = """
        local h = redis.call('HMGET', KEYS[1], 'epoch', 'at')
        if h[1] and tonumber(h[1]) > tonumber(ARGV[1]) then return -1 end
        if h[2] and tonumber(h[2]) >= tonumber(ARGV[2]) then return 0 end
        redis.call('HSET', KEYS[1], 'epoch', ARGV[1], 'at', ARGV[2], 'body', ARGV[3])
        redis.call('PEXPIRE', KEYS[1], ARGV[4])
        redis.call('PUBLISH', ARGV[5], ARGV[3])
        return 1""";

    /** Removes the position but keeps the new epoch for an hour, as a guard against nodes that have not heard of the change yet. */
    private static final String HIDE = """
        redis.call('HDEL', KEYS[1], 'at', 'body')
        redis.call('HSET', KEYS[1], 'epoch', ARGV[1])
        redis.call('PEXPIRE', KEYS[1], 3600000)
        redis.call('PUBLISH', ARGV[2], ARGV[3])
        return 1""";

    private static final Logger log = LoggerFactory.getLogger(Bus.class);

    private final RedisClient client;
    private final StatefulRedisConnection<String, String> commands;
    private final StatefulRedisPubSubConnection<String, String> channels;
    private final JsonMapper json;
    private final long ttlMillis;
    private final AtomicBoolean uncertain = new AtomicBoolean();
    private volatile Listener listener;

    Bus(FriendsProperties p, JsonMapper json) {
        RedisURI uri = RedisURI.create(p.redisUri());
        uri.setTimeout(Duration.ofMillis(500));
        this.client = RedisClient.create(uri);
        // Positions are worth nothing when they are old: fail at once instead of queueing them until Redis is back.
        client.setOptions(ClientOptions.builder().disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS).timeoutOptions(TimeoutOptions.enabled(Duration.ofMillis(500)))
            .socketOptions(SocketOptions.builder().connectTimeout(Duration.ofSeconds(2)).build()).build());
        this.commands = client.connect();
        this.channels = client.connectPubSub();
        this.json = json;
        this.ttlMillis = p.positionTtl().toMillis();
        channels.addListener(new RedisPubSubAdapter<>() {
            @Override public void message(String channel, String body) { received(channel, body); }
        });
        channels.sync().subscribe(CONTROL);
    }

    void listen(Listener l) { this.listener = l; }

    private void received(String channel, String body) {
        Listener l = listener;
        if (l == null) return;
        try {
            if (channel.equals(CONTROL)) { l.reload(body); return; }
            Wire w = json.readValue(body, Wire.class);
            if (w.lat() == null) l.gone(w.user()); else l.position(position(w));
        } catch (RuntimeException e) {
            log.warn("a message on a channel could not be used: {}", e.toString());       // one bad message must not end the listening
        }
    }

    private static Position position(Wire w) { return new Position(w.user(), new Geo.Spot(w.lat(), w.lng()), w.at(), w.approximate()); }

    private static String key(String user) { return "loc:{" + user + "}"; }

    private static String channel(String user) { return "loc:" + user; }

    public Outcome publish(Position p, long epoch) {
        String body = json.writeValueAsString(new Wire(p.user(), p.spot().lat(), p.spot().lng(), p.at(), p.approximate()));
        Long r = commands.sync().eval(PUBLISH, ScriptOutputType.INTEGER, new String[] {key(p.user())}, Long.toString(epoch), Long.toString(p.at()), body, Long.toString(ttlMillis), channel(p.user()));
        return r == 1 ? Outcome.PUBLISHED : r == 0 ? Outcome.LATE : Outcome.OUTDATED_SETTING;
    }

    /** The person changed the setting: what was visible before is not visible any more. */
    public void hide(String user, long epoch, long at) {
        commands.sync().eval(HIDE, ScriptOutputType.INTEGER, new String[] {key(user)}, Long.toString(epoch), channel(user), json.writeValueAsString(new Wire(user, null, null, at, false)));
    }

    /** Tells every node to read the friends and the setting of this person again. */
    public void reload(String user) { commands.sync().publish(CONTROL, user); }

    /** The latest positions of these people; whoever is missing in the answer has none. */
    public Map<String, Position> latest(Collection<String> users) {
        Map<String, Position> out = new HashMap<>();
        List<String> all = List.copyOf(users);
        for (int from = 0; from < all.size(); from += 500) {              // in portions: one huge answer would hold up the positions of everybody else
            List<RedisFuture<String>> asked = new ArrayList<>();
            for (String u : all.subList(from, Math.min(all.size(), from + 500))) asked.add(commands.async().hget(key(u), "body"));
            if (!LettuceFutures.awaitAll(Duration.ofMillis(500), asked.toArray(RedisFuture[]::new))) throw new RedisException("no answer in time");
            for (var f : asked) {
                String body = f.toCompletableFuture().join();
                if (body != null) { Position p = position(json.readValue(body, Wire.class)); out.put(p.user(), p); }
            }
        }
        return out;
    }

    @Override public void join(String user) { send(() -> channels.async().subscribe(channel(user))); }

    @Override public void leave(String user) { send(() -> channels.async().unsubscribe(channel(user))); }

    /** Not waited for: the lock of the book is held. A command that fails leaves a mark, and the reconciler joins everything again. */
    private void send(Supplier<RedisFuture<Void>> command) {
        try {
            command.get().whenComplete((ok, e) -> { if (e != null) uncertain.set(true); });
        } catch (RedisException e) {
            uncertain.set(true);
        }
    }

    /** Whether a subscription may be missing; asking clears the mark. */
    boolean subscriptionsUncertain() { return uncertain.getAndSet(false); }

    boolean up() { return commands.isOpen() && channels.isOpen(); }

    @PreDestroy void close() {
        channels.close();
        commands.close();
        client.shutdown(Duration.ZERO, Duration.ofSeconds(2));
    }
}
