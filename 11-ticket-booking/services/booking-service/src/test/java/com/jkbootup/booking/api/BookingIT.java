package com.jkbootup.booking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.booking.core.PaymentGateway;
import com.jkbootup.booking.core.SimulatedPayments;
import com.jkbootup.booking.service.BookingService;
import com.jkbootup.booking.service.BookingService.ApiException;
import com.jkbootup.booking.service.WaitingRoom;
import com.jkbootup.booking.store.BookingStore.Event;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Real PostgreSQL and Redis through Testcontainers. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@SpringBootTest(properties = {"booking.token-secret=0123456789abcdef0123456789abcdef", "booking.dev-tokens=true", "booking.sweeper-enabled=false", "booking.seat-map-cache=0s"})
class BookingIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    static final class MutableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-07T10:00:00Z"));
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId z) { return this; }
        public Instant instant() { return now.get(); }
        void advance(Duration d) { now.updateAndGet(i -> i.plus(d)); }
    }

    /** Payments with a slow variant: {@code pay_slow} takes 200 s, so the hold runs out during the charge. */
    static final class TestPayments implements PaymentGateway {
        final SimulatedPayments inner = new SimulatedPayments();
        MutableClock clock;
        BookingService service;

        public Result charge(String key, long amount, String token) {
            if ("pay_slow".equals(token)) { clock.advance(Duration.ofSeconds(200)); service.sweep(); }
            return inner.charge(key, amount, token);
        }

        public void refund(String reference) { inner.refund(reference); }
    }

    @TestConfiguration
    static class Config {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }

        @Bean @Primary TestPayments testPayments() { return new TestPayments(); }
    }

    @Autowired BookingService service;
    @Autowired WaitingRoom room;
    @Autowired MutableClock clock;
    @Autowired TestPayments payments;
    @Autowired JdbcClient db;

    private int n = 0;

    private String user() { return "u" + (++n) + "x" + new Random().nextInt(1_000_000); }

    private Event event(int rows, int perRow) { return service.createEvent("admin", "Concert", rows, perRow, 5000, false, 50, 120); }

    private void wire() { payments.clock = clock; payments.service = service; }

    @Test
    void fiftyBuyersRaceForOneSeatAndExactlyOneWins() throws Exception {
        Event e = event(1, 5);
        int buyers = 50;
        AtomicInteger won = new AtomicInteger(), lost = new AtomicInteger();
        List<Callable<Void>> jobs = new ArrayList<>();
        for (int i = 0; i < buyers; i++) {
            String u = user();
            jobs.add(() -> {
                try { service.hold(u, e.id(), List.of("A-3")); won.incrementAndGet(); } catch (ApiException x) { if (x.code.equals("SEATS_UNAVAILABLE")) lost.incrementAndGet(); else throw x; }
                return null;
            });
        }
        runAll(jobs);
        assertThat(won.get()).isEqualTo(1);
        assertThat(lost.get()).isEqualTo(buyers - 1);
        assertThat(service.counts(e.id()).held()).isEqualTo(1);
    }

    @Test
    void overlappingSeatSetsInAnyOrderNeitherDeadlockNorOversell() throws Exception {
        Event e = event(2, 10);                        // 20 seats, 60 buyers each wanting 3 of them in random order
        List<String> all = new ArrayList<>();
        for (int r = 0; r < 2; r++) for (int s = 1; s <= 10; s++) all.add((r == 0 ? "A" : "B") + "-" + s);
        AtomicInteger holds = new AtomicInteger();
        List<Callable<Void>> jobs = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            String u = user();
            Random rnd = new Random(i);
            jobs.add(() -> {
                List<String> pick = new ArrayList<>(all);
                Collections.shuffle(pick, rnd);
                try { service.hold(u, e.id(), pick.subList(0, 3)); holds.incrementAndGet(); } catch (ApiException x) { if (!x.code.equals("SEATS_UNAVAILABLE")) throw x; }
                return null;
            });
        }
        runAll(jobs);
        assertThat(holds.get()).isBetween(1, 6);       // 20 seats / 3 = at most 6 disjoint holds
        assertThat(service.counts(e.id()).held()).isEqualTo(holds.get() * 3L);
        assertThat(db.sql("SELECT count(*) FROM (SELECT hold_id FROM seats WHERE event_id = :e::uuid AND status = 'HELD' GROUP BY hold_id HAVING count(*) <> 3) x").param("e", e.id()).query(Long.class).single()).isZero();
    }

    @Test
    void manyBuyersManySeatsNeverSellASeatTwice() throws Exception {
        Event e = event(10, 10);                       // 100 seats, 300 buyers each trying random single seats until they get one
        AtomicInteger holds = new AtomicInteger();
        List<Callable<Void>> jobs = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            String u = user();
            Random rnd = new Random(i);
            jobs.add(() -> {
                for (int attempt = 0; attempt < 30; attempt++) {
                    String seat = (char) ('A' + rnd.nextInt(10)) + "-" + (1 + rnd.nextInt(10));
                    try { var h = service.hold(u, e.id(), List.of(seat)); service.confirm(u, h.id(), "pay_ok"); holds.incrementAndGet(); return null; } catch (ApiException x) { if (!x.code.equals("SEATS_UNAVAILABLE")) throw x; }
                }
                return null;
            });
        }
        runAll(jobs);
        var c = service.counts(e.id());
        assertThat(c.sold()).isEqualTo(holds.get());
        assertThat(c.sold() + c.available() + c.held()).isEqualTo(100);
        assertThat(c.sold()).isGreaterThan(60);
        assertThat(db.sql("SELECT count(*) FROM (SELECT seats FROM bookings WHERE event_id = :e::uuid) b, unnest(b.seats) s GROUP BY s HAVING count(*) > 1").param("e", e.id()).query(Long.class).list()).isEmpty();
    }

    @Test
    void anExpiredHoldFreesItsSeatsWithoutTheSweeperAndCannotBeConfirmed() {
        Event e = event(1, 3);
        String a = user(), b = user();
        var h = service.hold(a, e.id(), List.of("A-1", "A-2"));
        assertThatThrownBy(() -> service.hold(b, e.id(), List.of("A-2"))).isInstanceOf(ApiException.class).extracting("code").isEqualTo("SEATS_UNAVAILABLE");
        clock.advance(Duration.ofSeconds(121));
        assertThat(service.counts(e.id()).available()).isEqualTo(3);
        var h2 = service.hold(b, e.id(), List.of("A-2"));                                // takes over the stale seat
        assertThat(h2.seats()).containsExactly("A-2");
        assertThatThrownBy(() -> service.confirm(a, h.id(), "pay_ok")).isInstanceOf(ApiException.class).extracting("code").isEqualTo("HOLD_EXPIRED");
        assertThat(service.sweep()).isGreaterThanOrEqualTo(1);
        assertThat(service.counts(e.id()).held()).isEqualTo(1);                          // only b's hold remains; a's sweep did not touch A-2
        assertThat(service.getHold(a, h.id()).status()).isEqualTo("EXPIRED");
    }

    @Test
    void confirmSellsTheSeatsAndIsIdempotent() {
        Event e = event(1, 4);
        String u = user();
        var h = service.hold(u, e.id(), List.of("A-1", "A-2"));
        assertThat(h.totalCents()).isEqualTo(10000);
        var first = service.confirm(u, h.id(), "pay_ok");
        var again = service.confirm(u, h.id(), "pay_ok");
        assertThat(first.repeated()).isFalse();
        assertThat(again.repeated()).isTrue();
        assertThat(again.booking().id()).isEqualTo(first.booking().id());
        assertThat(db.sql("SELECT count(*) FROM bookings WHERE hold_id = :h::uuid").param("h", h.id()).query(Long.class).single()).isEqualTo(1);
        assertThat(service.counts(e.id()).sold()).isEqualTo(2);
        assertThat(service.bookings(u)).hasSize(1);
        assertThatThrownBy(() -> service.hold(user(), e.id(), List.of("A-1"))).extracting("code").isEqualTo("SEATS_UNAVAILABLE");
    }

    @Test
    void aDeclinedPaymentKeepsTheHoldSoTheBuyerCanRetry() {
        Event e = event(1, 2);
        String u = user();
        var h = service.hold(u, e.id(), List.of("A-1"));
        assertThatThrownBy(() -> service.confirm(u, h.id(), "pay_declined")).extracting("code").isEqualTo("PAYMENT_DECLINED");
        assertThat(service.getHold(u, h.id()).status()).isEqualTo("ACTIVE");
        assertThat(service.confirm(u, h.id(), "pay_ok_card2").booking().seats()).containsExactly("A-1");
    }

    @Test
    void aPaymentThatOutlastsTheHoldIsRefundedAndSellsNothing() {
        wire();
        Event e = event(1, 2);
        String u = user();
        var h = service.hold(u, e.id(), List.of("A-1"));
        assertThatThrownBy(() -> service.confirm(u, h.id(), "pay_slow")).extracting("code").isEqualTo("HOLD_EXPIRED");
        assertThat(payments.inner.refunded).isNotEmpty();
        assertThat(service.counts(e.id()).sold()).isZero();
        assertThat(service.counts(e.id()).available()).isEqualTo(2);
    }

    @Test
    void oneLiveHoldPerBuyerLimitsAndValidation() {
        Event e = event(1, 10);
        String u = user();
        var h = service.hold(u, e.id(), List.of("A-1"));
        assertThatThrownBy(() -> service.hold(u, e.id(), List.of("A-2"))).extracting("code").isEqualTo("ALREADY_HAS_HOLD");
        service.release(u, h.id());
        assertThat(service.counts(e.id()).available()).isEqualTo(10);
        assertThatThrownBy(() -> service.hold(u, e.id(), List.of("A-1", "A-2", "A-3", "A-4", "A-5", "A-6", "A-7"))).extracting("code").isEqualTo("TOO_MANY_SEATS");
        assertThatThrownBy(() -> service.hold(u, e.id(), List.of("Z-99"))).extracting("code").isEqualTo("UNKNOWN_SEAT");
        assertThatThrownBy(() -> service.hold(u, e.id(), List.of("A-1", "A-1"))).extracting("code").isEqualTo("DUPLICATE_SEATS");
        assertThatThrownBy(() -> service.hold(u, e.id(), List.of("bad seat"))).extracting("code").isEqualTo("INVALID_SEAT");
        var again = service.hold(u, e.id(), List.of("A-1"));
        assertThatThrownBy(() -> service.getHold(user(), again.id())).extracting("code").isEqualTo("NOT_YOUR_HOLD");
        assertThatThrownBy(() -> service.createEvent("mallory", "x", 1, 1, 1, false, 1, null)).extracting("code").isEqualTo("NOT_ADMIN");
    }

    @Test
    void theWaitingRoomLetsBuyersInInOrderAtTheChosenRate() {
        Event e = service.createEvent("admin", "Flash sale", 2, 10, 9900, true, 2, 120);
        String[] u = {user(), user(), user(), user(), user()};
        for (int i = 0; i < 5; i++) assertThat(service.joinQueue(e.id(), u[i]).ticket()).isEqualTo(service.queueStatus(e.id(), u[i]).ticket());
        long t0 = service.queueStatus(e.id(), u[0]).ticket();
        assertThat(service.joinQueue(e.id(), u[3]).ticket()).isEqualTo(t0 + 3);                      // joining again keeps the place
        assertThatThrownBy(() -> service.hold(u[0], e.id(), List.of("A-1"))).extracting("code").isEqualTo("NOT_ADMITTED");
        room.admitNow(e.id(), (int) t0 - 1);                                                         // tickets of earlier tests in the same Redis: skip them
        assertThat(service.queueStatus(e.id(), u[0]).admitted()).isFalse();
        room.admitNow(e.id(), 2);
        assertThat(service.queueStatus(e.id(), u[0]).admitted()).isTrue();
        assertThat(service.queueStatus(e.id(), u[1]).admitted()).isTrue();
        var s2 = service.queueStatus(e.id(), u[2]);
        assertThat(s2.admitted()).isFalse();
        assertThat(s2.position()).isEqualTo(1);
        assertThat(service.hold(u[0], e.id(), List.of("A-1")).seats()).containsExactly("A-1");
        assertThatThrownBy(() -> service.hold(u[2], e.id(), List.of("A-2"))).extracting("code").isEqualTo("NOT_ADMITTED");
        room.admitNow(e.id(), 1);
        assertThat(service.hold(u[2], e.id(), List.of("A-2")).seats()).containsExactly("A-2");
    }

    private static void runAll(List<Callable<Void>> jobs) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(32)) {
            for (Future<Void> f : pool.invokeAll(jobs)) f.get();
        }
    }
}
