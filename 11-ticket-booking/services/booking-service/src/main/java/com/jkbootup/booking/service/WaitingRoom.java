package com.jkbootup.booking.service;

import com.jkbootup.booking.BookingProperties;
import com.jkbootup.booking.store.BookingStore;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Admission control for flash sales. Buyers take a ticket number (first come, first served, stable across retries); a controller lets in
 * {@code admitPerSecond} numbers per second; only an admitted buyer holds a pass, and only a pass lets a buyer hold seats. The database
 * therefore sees a steady, chosen rate however many people arrive at once. All state is in Redis and atomic; any node can serve any call.
 */
@Component
public class WaitingRoom {
    private static final Logger log = LoggerFactory.getLogger(WaitingRoom.class);
    /** admitted = min(issued, admitted + n), in one step. */
    private static final DefaultRedisScript<Long> ADMIT = new DefaultRedisScript<>(
            "local issued = tonumber(redis.call('GET', KEYS[1]) or '0') local adm = tonumber(redis.call('GET', KEYS[2]) or '0') "
                    + "local n = math.min(issued, adm + tonumber(ARGV[1])) redis.call('SET', KEYS[2], n) return n", Long.class);

    public record Status(long ticket, long position, boolean admitted) {}

    private final StringRedisTemplate redis;
    private final BookingStore store;
    private final BookingProperties props;

    WaitingRoom(StringRedisTemplate redis, BookingStore store, BookingProperties props) {
        this.redis = redis;
        this.store = store;
        this.props = props;
    }

    private static String next(String e) { return "wr:" + e + ":next"; }
    private static String admittedKey(String e) { return "wr:" + e + ":admitted"; }
    private static String ticketKey(String e, String u) { return "wr:" + e + ":t:" + u; }
    private static String passKey(String e, String u) { return "wr:" + e + ":pass:" + u; }

    /** Takes a place in the line (the same buyer joining again keeps the first place). */
    public Status join(String event, String user) {
        String tk = ticketKey(event, user);
        String existing = redis.opsForValue().get(tk);
        if (existing == null) {
            Long n = redis.opsForValue().increment(next(event));
            if (n == null) throw new IllegalStateException("redis returned no ticket");
            redis.opsForValue().setIfAbsent(tk, Long.toString(n), Duration.ofHours(6));
        }
        return status(event, user);
    }

    public Status status(String event, String user) {
        String t = redis.opsForValue().get(ticketKey(event, user));
        if (t == null) return new Status(0, 0, false);
        long ticket = Long.parseLong(t);
        String a = redis.opsForValue().get(admittedKey(event));
        long admitted = a == null ? 0 : Long.parseLong(a);
        if (ticket <= admitted) {
            redis.opsForValue().setIfAbsent(passKey(event, user), "1", props.passTtl());
            return new Status(ticket, 0, true);
        }
        return new Status(ticket, ticket - admitted, false);
    }

    /** True if the buyer holds a pass, or has just been reached by the line (the pass is then issued). */
    public boolean hasPass(String event, String user) { return Boolean.TRUE.equals(redis.hasKey(passKey(event, user))) || status(event, user).admitted(); }

    /** Every node runs this; the NX key makes only one of them admit in a given second. */
    @Scheduled(fixedDelayString = "${booking.admit-interval:1s}")
    void admit() {
        if (!props.sweeperEnabled()) return;
        try {
            for (BookingStore.Event e : store.waitingRoomEvents()) {
                if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("wr:" + e.id() + ":tick", "1", Duration.ofMillis(900)))) {
                    redis.execute(ADMIT, List.of(next(e.id()), admittedKey(e.id())), Integer.toString(e.admitPerSecond()));
                }
            }
        } catch (RuntimeException ex) {
            log.warn("waiting room: {}", ex.toString());
        }
    }

    /** For tests and operators: admit n more now. */
    public void admitNow(String event, int n) { redis.execute(ADMIT, List.of(next(event), admittedKey(event)), Integer.toString(n)); }
}
