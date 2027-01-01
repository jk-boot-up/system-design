package com.jkbootup.proximity.friends;

import com.jkbootup.proximity.friends.core.Geo;
import com.jkbootup.proximity.friends.core.Outbox;
import com.jkbootup.proximity.friends.core.Position;
import com.jkbootup.proximity.friends.core.SubscriptionBook;
import com.jkbootup.proximity.friends.core.UpdateGate;
import com.jkbootup.proximity.friends.core.Viewer;
import io.lettuce.core.RedisException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** All connections of this node, and what flows between them and the bus. */
@Service
public class Hub implements Bus.Listener {
    /** One connection. The gate, the setting and the status are guarded by the connection itself. */
    static final class Connection {
        final String user;
        final Outbox outbox = new Outbox();
        final Viewer viewer;
        final UpdateGate gate;
        FriendStore.Sharing sharing = FriendStore.Sharing.DEFAULT;
        String status = "live";
        boolean closed;

        Connection(String user, Viewer viewer, UpdateGate gate) { this.user = user; this.viewer = viewer; this.gate = gate; }
    }

    private static final Logger log = LoggerFactory.getLogger(Hub.class);

    private final Bus bus;
    private final FriendStore store;
    private final FriendsProperties props;
    private final JsonMapper json;
    private final Clock clock;
    private final SubscriptionBook<Connection> book;
    private final Map<String, Set<Connection>> byUser = new ConcurrentHashMap<>();
    private final Counter published, stopped, late, failed, delivered, conflated;
    private final Timer delay;

    Hub(Bus bus, FriendStore store, FriendsProperties props, JsonMapper json, Clock clock, MeterRegistry metrics) {
        this.bus = bus;
        this.store = store;
        this.props = props;
        this.json = json;
        this.clock = clock;
        this.book = new SubscriptionBook<>(bus);
        this.published = metrics.counter("friends.updates", "result", "published");
        this.stopped = metrics.counter("friends.updates", "result", "stopped");
        this.late = metrics.counter("friends.updates", "result", "late");
        this.failed = metrics.counter("friends.updates", "result", "failed");
        this.delivered = metrics.counter("friends.sights");
        this.conflated = metrics.counter("friends.sights.conflated");
        this.delay = metrics.timer("friends.delivery.delay");
        Gauge.builder("friends.connections", byUser, m -> m.values().stream().mapToInt(Set::size).sum()).register(metrics);
        Gauge.builder("friends.channels", book, b -> b.users().size()).register(metrics);
        bus.listen(this);
    }

    Connection connect(String user) {
        Connection c = new Connection(user, new Viewer(props.nearbyMetres(), props.nearbyMetres() * 1.1),
            new UpdateGate(props.minInterval().toMillis(), props.minMoveMetres(), props.heartbeat().toMillis()));
        byUser.compute(user, (u, s) -> { Set<Connection> all = s == null ? ConcurrentHashMap.newKeySet() : s; all.add(c); return all; });
        try {
            // Known to the node first, then read the database: a change that happens in between arrives as a reload.
            FriendStore.Sharing sharing = store.sharing(user);
            synchronized (c) { if (sharing.epoch() > c.sharing.epoch()) c.sharing = sharing; }
            c.outbox.offer("welcome", json.writeValueAsString(Map.of("type", "welcome", "user", user, "nearbyMetres", props.nearbyMetres(), "sharing", sharing.mode())));
            friends(c, store.friendsOf(user));
        } catch (RuntimeException e) {
            disconnect(c);
            throw e;
        }
        return c;
    }

    void disconnect(Connection c) {
        synchronized (c) {
            if (c.closed) return;
            c.closed = true;
            for (String f : c.viewer.friends()) book.remove(f, c);
        }
        c.outbox.close();
        byUser.computeIfPresent(c.user, (u, s) -> { s.remove(c); return s.isEmpty() ? null : s; });
    }

    /** Gives a connection its list of friends: joins and leaves channels, and catches up with what was said before it listened. */
    private void friends(Connection c, Set<String> now) {
        Set<String> added;
        synchronized (c) {
            if (c.closed) return;
            Set<String> before = c.viewer.friends();
            added = new HashSet<>(now);
            added.removeAll(before);
            see(c, () -> c.viewer.friends(now));
            for (String f : before) if (!now.contains(f)) book.remove(f, c);
            for (String f : added) book.add(f, c);
        }
        if (added.isEmpty()) return;
        // Listen first, then ask for the latest: the other way round, a position said between the two would be lost.
        try {
            bus.latest(added).values().forEach(p -> see(c, () -> c.viewer.friendMoved(p).stream().toList()));
        } catch (RedisException e) {
            log.warn("the latest positions could not be read; the next reconciliation will: {}", e.toString());
        }
    }

    /** A person moved. The exact position goes into their own viewer; what leaves this method is snapped if they chose so. */
    void moved(Connection c, Geo.Spot to) {
        synchronized (c) {
            if (c.closed) return;
            see(c, () -> c.viewer.moved(to));
            if (c.sharing.mode() == FriendStore.Mode.OFF) return;
            long now = clock.millis();
            if (!c.gate.pass(to, now)) { stopped.increment(); return; }
            try {
                Bus.Outcome o = publish(c, to, now);
                if (o == Bus.Outcome.OUTDATED_SETTING) {                  // the setting changed on another node and the news has not reached us
                    c.sharing = store.sharing(c.user);
                    if (c.sharing.mode() == FriendStore.Mode.OFF) return;
                    o = publish(c, to, now);
                }
                (o == Bus.Outcome.PUBLISHED ? published : late).increment();
                status(c, "live");
            } catch (RedisException | DataAccessException e) {
                failed.increment();
                c.gate.forget();
                status(c, "interrupted");                                 // the app can say so instead of showing old positions as new
            }
        }
    }

    private Bus.Outcome publish(Connection c, Geo.Spot to, long now) {
        boolean approximate = c.sharing.mode() == FriendStore.Mode.APPROXIMATE;
        return bus.publish(new Position(c.user, approximate ? Geo.snap(to, props.approximateCellMetres()) : to, now, approximate), c.sharing.epoch());
    }

    private void status(Connection c, String state) {
        if (c.status.equals(state)) return;
        c.status = state;
        c.outbox.offer("status", json.writeValueAsString(Map.of("type", "status", "state", state)));
    }

    /** Looking and putting into the outbox are one step: two threads must not swap "near" and "not near" between the two. */
    private void see(Connection c, Supplier<List<Viewer.Sight>> look) {
        synchronized (c.viewer) { look.get().forEach(s -> send(c, s)); }
    }

    private void send(Connection c, Viewer.Sight s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "friend");
        m.put("user", s.friend());
        m.put("near", s.near());
        if (s.near()) {
            m.put("lat", s.position().spot().lat());
            m.put("lng", s.position().spot().lng());
            m.put("distanceMetres", Math.round(s.distance() / 10) * 10);
            m.put("approximate", s.position().approximate());
            m.put("at", s.position().at());
            delay.record(Math.max(0, clock.millis() - s.position().at()), TimeUnit.MILLISECONDS);
        }
        delivered.increment();
        if (c.outbox.offer("friend:" + s.friend(), json.writeValueAsString(m))) conflated.increment();
    }

    // ---- what the bus tells ----

    @Override public void position(Position p) { for (Connection c : book.of(p.user())) see(c, () -> c.viewer.friendMoved(p).stream().toList()); }

    @Override public void gone(String user) { for (Connection c : book.of(user)) see(c, () -> c.viewer.friendGone(user, Long.MAX_VALUE).stream().toList()); }

    @Override
    public void reload(String user) {
        Set<Connection> mine = byUser.getOrDefault(user, Set.of());
        if (mine.isEmpty()) return;
        // Reads the database, so it must not run on the network thread that brought the news.
        Thread.ofVirtual().name("reload").start(() -> {
            try {
                FriendStore.Sharing sharing = store.sharing(user);
                Set<String> friends = store.friendsOf(user);
                for (Connection c : mine) {
                    synchronized (c) {
                        if (sharing.epoch() > c.sharing.epoch()) { c.sharing = sharing; c.gate.forget(); }
                    }
                    friends(c, friends);
                }
            } catch (DataAccessException e) {
                log.warn("the change of a person could not be read; the next reconciliation will: {}", e.toString());
            }
        });
    }

    // ---- what people change ----

    boolean link(String from, String to) {
        boolean friends = store.link(from, to);
        if (friends) tell(from, to);
        return friends;
    }

    void unlink(String a, String b) {
        store.unlink(a, b);
        tell(a, b);
    }

    FriendStore.Sharing share(String user, FriendStore.Mode mode) {
        FriendStore.Sharing s = store.share(user, mode);
        try {
            bus.hide(user, s.epoch(), clock.millis());
        } catch (RedisException e) {
            // Honest instead of comfortable: the person must know that the old position may stay visible until it runs out.
            throw new ApiException(503, "hide-incomplete", "the setting is stored, but the position already shared may stay visible for up to " + props.positionTtl().toSeconds() + " seconds; try again");
        }
        tell(user);
        return s;
    }

    private void tell(String... users) {
        for (String u : users) {
            try { bus.reload(u); } catch (RedisException e) { log.warn("the news did not reach the other nodes; their reconciliation will find it: {}", e.toString()); }
        }
    }

    /**
     * The safety net. Messages on a channel are sent once and never again: whatever was lost while a connection was broken is found here, by
     * comparing with the stores. It also notices positions that ran out, which no message announces.
     */
    @Scheduled(fixedDelayString = "${friends.reconcile-interval}")
    void reconcile() {
        try {
            if (bus.subscriptionsUncertain()) book.joinAll();
            Map<String, Set<String>> friends = byUser.isEmpty() ? Map.of() : store.friendsOf(byUser.keySet());
            for (var e : friends.entrySet()) for (Connection c : byUser.getOrDefault(e.getKey(), Set.of())) friends(c, e.getValue());
            Set<String> watched = book.users();
            if (watched.isEmpty()) return;
            long asked = clock.millis();
            Map<String, Position> latest = bus.latest(watched);
            for (String u : watched) {
                Position p = latest.get(u);
                if (p != null) position(p);
                // Only what we knew when we asked: a position that arrived since then is newer than the answer "there is none".
                else for (Connection c : book.of(u)) see(c, () -> c.viewer.friendGone(u, asked).stream().toList());
            }
        } catch (RedisException | DataAccessException e) {
            log.warn("reconciliation will be tried again: {}", e.toString());
        }
    }

    /** The answer without a connection: for an app that opens for a moment, and for comparison with the push way. */
    List<Viewer.Sight> nearby(String user, Geo.Spot at) {
        Viewer v = new Viewer(props.nearbyMetres(), props.nearbyMetres());
        Set<String> friends = store.friendsOf(user);
        v.friends(friends);
        v.moved(at);
        Map<String, Viewer.Sight> out = new HashMap<>();
        for (Position p : bus.latest(friends).values()) v.friendMoved(p).ifPresent(s -> out.put(s.friend(), s));
        return out.values().stream().sorted(Comparator.comparingDouble(Viewer.Sight::distance)).toList();
    }
}
