package com.jkbootup.hotel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.hotel.booking.BookingService;
import com.jkbootup.hotel.booking.BookingService.HoldCommand;
import com.jkbootup.hotel.booking.FrontDesk;
import com.jkbootup.hotel.core.RatePlan;
import com.jkbootup.hotel.core.Status;
import com.jkbootup.hotel.core.Stay;
import com.jkbootup.hotel.core.Tokens;
import com.jkbootup.hotel.core.Tokens.Caller;
import com.jkbootup.hotel.core.Tokens.Role;
import com.jkbootup.hotel.events.EventRelay;
import com.jkbootup.hotel.events.GuestMailer;
import com.jkbootup.hotel.inventory.Strategy;
import com.jkbootup.hotel.lab.RaceLab;
import com.jkbootup.hotel.payments.Payments;
import com.jkbootup.hotel.search.SearchService;
import com.jkbootup.hotel.store.Catalogue;
import com.jkbootup.hotel.store.Catalogue.Hotel;
import com.jkbootup.hotel.store.Catalogue.Night;
import com.jkbootup.hotel.store.Catalogue.RoomType;
import com.jkbootup.hotel.store.Reservations;
import com.jkbootup.hotel.store.Reservations.Reservation;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The whole service on real PostgreSQL and Redis, with a clock and a payment provider the tests control. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@Timeout(120)      // seconds per test: a hang becomes a failure with a name
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"hotel.token-secret=0123456789abcdef0123456789abcdef", "hotel.jobs-enabled=false", "logging.structured.format.console="})
class HotelIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-alpine");
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.4.8-alpine").withExposedPorts(6379);

    static { POSTGRES.start(); REDIS.start(); }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    static final Instant START = Instant.parse("2027-03-01T10:00:00Z");
    static final LocalDate MON = LocalDate.of(2027, 3, 1);

    static final class TestClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(START);
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId z) { return this; }
        public Instant instant() { return now.get(); }
        void advance(Duration d) { now.updateAndGet(i -> i.plus(d)); }
    }

    /** A provider with a memory. "pay_lost" takes the money and loses the answer; "pay_crash" kills the caller after the money moved; "pay_never" loses the request. */
    static final class TestPayments implements Payments {
        final Map<String, Outcome> book = new HashMap<>();
        final Map<String, Long> refunds = new HashMap<>();
        boolean down;

        public synchronized Result charge(String key, long cents, String currency, String token) {
            if (down || token.equals("pay_never")) return Result.UNKNOWN;
            book.putIfAbsent(key, token.equals("pay_declined") ? Outcome.DECLINED : Outcome.APPROVED);
            if (token.equals("pay_crash")) throw new IllegalStateException("process killed");
            return token.equals("pay_lost") ? Result.UNKNOWN : new Result(book.get(key), "ch_" + key);
        }

        public synchronized Result settle(String key) { return down ? Result.UNKNOWN : new Result(book.computeIfAbsent(key, k -> Outcome.VOIDED), "ch_" + key); }

        public synchronized boolean refund(String key, long cents) { if (!down) refunds.putIfAbsent(key, cents); return !down; }
    }

    @TestConfiguration
    static class Beans {
        @Bean @Primary TestClock testClock() { return new TestClock(); }
        @Bean @Primary TestPayments testPayments() { return new TestPayments(); }
    }

    @Autowired BookingService booking;
    @Autowired FrontDesk desk;
    @Autowired SearchService search;
    @Autowired Catalogue catalogue;
    @Autowired Reservations store;
    @Autowired RaceLab lab;
    @Autowired EventRelay relay;
    @Autowired GuestMailer mailer;
    @Autowired JdbcClient db;
    @Autowired TestClock clock;
    @Autowired TestPayments payments;

    /** Each test starts at the same moment with empty tables. Without this, a night that one test had used up would lie in the future of the next. */
    @BeforeEach void reset() {
        clock.now.set(START);
        payments.down = false;
        db.sql("TRUNCATE hotels, reservations, idempotency_keys, outbox, guest_messages CASCADE").update();
    }

    /** Whatever a test did, the counters must still be what the reservations add up to. */
    @AfterEach void the_books_balance() { assertThat(store.drift(clock.instant())).isEmpty(); }

    // ---- helpers

    private Hotel hotel(String zone) { String n = "Hotel " + UUID.randomUUID(); return catalogue.createHotel(n, "City " + n, ZoneId.of(zone), "EUR"); }
    private RoomType type(Hotel h, int rooms, int overbook) { return catalogue.createRoomType(h, "Double", 2, rooms, overbook, 10_000, 0, 60); }
    private RoomType type(int rooms) { return type(hotel("Europe/Berlin"), rooms, 0); }
    private static String key() { return UUID.randomUUID().toString(); }
    private static HoldCommand want(RoomType t, int from, int to) { return new HoldCommand(t.id(), MON.plusDays(from), MON.plusDays(to), 1, 2, RatePlan.FLEX); }
    private Reservation hold(String guest, RoomType t, int from, int to) { return booking.hold(guest, key(), want(t, from, to)).reservation(); }
    private Reservation booked(String guest, RoomType t, int from, int to) { return booking.confirm(guest, hold(guest, t, from, to).id(), "pay_ok"); }
    private Night night(RoomType t, int n) { return catalogue.nights(t.id(), MON.plusDays(n), MON.plusDays(n + 1)).getFirst(); }
    private static String code(Throwable t) { return t instanceof ApiException a ? a.code : t.toString(); }
    private static void refused(String code, org.assertj.core.api.ThrowableAssert.ThrowingCallable c) { assertThatThrownBy(c).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code).isEqualTo(code)); }

    /** Runs everything at once and returns "ok" or the refusal code per task. */
    private static List<String> together(List<Callable<Object>> tasks) throws Exception {
        try (var pool = Executors.newFixedThreadPool(16)) {
            List<String> out = new ArrayList<>();
            for (Future<Object> f : pool.invokeAll(tasks)) try { f.get(); out.add("ok"); } catch (java.util.concurrent.ExecutionException e) { out.add(code(e.getCause())); }
            return out;
        }
    }

    // ---- the race

    @ParameterizedTest
    @EnumSource(value = Strategy.class, names = "UNPROTECTED", mode = EnumSource.Mode.EXCLUDE)
    void every_protection_promises_exactly_the_rooms_that_exist(Strategy s) throws Exception {
        RaceLab.Result r = lab.race(s, 5, 200, 3);
        assertThat(r.promised()).isEqualTo(5);
        assertThat(r.counter()).isEqualTo(5);
        assertThat(r.oversold()).isZero();
        assertThat(r.refused() + r.gaveUp()).isEqualTo(195);
        assertThat(r.gaveUp()).isZero();
    }

    @Test void without_protection_guests_are_promised_rooms_that_do_not_exist() throws Exception {
        int oversold = 0;
        for (int i = 0; i < 20 && oversold == 0; i++) oversold = lab.race(Strategy.UNPROTECTED, 5, 200, 1).oversold();
        assertThat(oversold).as("the lost update shows itself within a few rounds").isPositive();
        assertThat(db.sql("SELECT count(*) FROM lab_nights").query(Integer.class).single()).as("the laboratory cleans up").isZero();
    }

    @Test void the_broken_strategy_cannot_be_configured() {
        assertThatThrownBy(() -> new HotelProperties("x", null, true, Strategy.UNPROTECTED, null, Duration.ofSeconds(20), null, 3, 30, 5, 60, null, "", Duration.ofSeconds(3), false)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void the_database_itself_refuses_a_counter_above_the_limit() {
        RoomType t = type(2);
        assertThatThrownBy(() -> db.sql("UPDATE room_nights SET sold = 3 WHERE room_type_id = :t").param("t", t.id()).update()).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("never_above_the_limit");
    }

    @Test void a_hundred_guests_and_three_rooms_make_three_holds() throws Exception {
        RoomType t = type(3);
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) { String g = "racer" + i; tasks.add(() -> hold(g, t, 5, 7)); }
        List<String> r = together(tasks);
        assertThat(r).filteredOn("ok"::equals).hasSize(3);
        assertThat(r).filteredOn("SOLD_OUT"::equals).hasSize(97);
        assertThat(night(t, 5).held()).isEqualTo(3);
    }

    @Test void overlapping_stays_of_every_length_neither_deadlock_nor_oversell() throws Exception {
        RoomType t = type(4);
        Random r = new Random(99);
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            String g = "mix" + i;
            int from = r.nextInt(10), to = from + 1 + r.nextInt(6);
            boolean leave = r.nextBoolean();
            tasks.add(() -> { Reservation x = booked(g, t, from, to); if (leave) booking.cancel(g, x.id()); return x; });
        }
        assertThat(together(tasks)).isSubsetOf("ok", "SOLD_OUT").contains("ok");
        for (int n = 0; n < 15; n++) assertThat(night(t, n).sold()).isBetween(0, 4);
    }

    @Test void one_full_night_refuses_the_whole_stay_and_names_the_night() {
        RoomType t = type(1);
        hold("anna", t, 6, 7);
        assertThatThrownBy(() -> hold("ben", t, 5, 8)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.code).isEqualTo("SOLD_OUT");
            assertThat(e.extra).containsEntry("fullNights", List.of(MON.plusDays(6).toString()));
        });
        assertThat(night(t, 5).held()).as("the free nights were given back").isZero();
        assertThat(night(t, 7).held()).isZero();
        hold("ben", t, 7, 8);       // arrives on the day anna leaves
    }

    // ---- idempotency and limits

    @Test void the_same_key_twenty_times_at_once_is_one_hold() throws Exception {
        RoomType t = type(10);
        String k = key();
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) tasks.add(() -> booking.hold("carla", k, want(t, 3, 5)));
        assertThat(together(tasks)).containsOnly("ok");
        assertThat(night(t, 3).held()).isEqualTo(1);
        assertThat(booking.all("carla")).hasSize(1);
    }

    @Test void a_key_belongs_to_one_request_and_one_guest() {
        RoomType t = type(10);
        String k = key();
        booking.hold("dora", k, want(t, 3, 5));
        refused("IDEMPOTENCY_KEY_REUSED", () -> booking.hold("dora", k, want(t, 3, 6)));
        assertThat(booking.hold("emil", k, want(t, 3, 5)).repeated()).isFalse();
        refused("IDEMPOTENCY_KEY_REQUIRED", () -> booking.hold("dora", null, want(t, 3, 5)));
    }

    @Test void a_guest_cannot_hoard_rooms() throws Exception {
        RoomType t = type(20);
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 12; i++) tasks.add(() -> hold("hoarder", t, 3, 5));
        assertThat(together(tasks)).filteredOn("ok"::equals).hasSize(3);
        assertThat(night(t, 3).held()).isEqualTo(3);
    }

    @Test void impossible_requests_are_refused_before_anything_is_locked() {
        RoomType t = type(5);
        refused("INVALID_STAY", () -> hold("fay", t, 5, 5));
        refused("STAY_IN_THE_PAST", () -> hold("fay", t, -1, 2));
        refused("STAY_TOO_LONG", () -> hold("fay", t, 0, 31));
        refused("NOT_ON_SALE", () -> hold("fay", t, 58, 62));
        refused("INVALID_GUESTS", () -> booking.hold("fay", key(), new HoldCommand(t.id(), MON, MON.plusDays(1), 1, 3, RatePlan.FLEX)));
        refused("ROOM_TYPE_NOT_FOUND", () -> booking.hold("fay", key(), new HoldCommand(-1, MON, MON.plusDays(1), 1, 1, RatePlan.FLEX)));
    }

    @Test void today_is_decided_by_the_hotels_clock() {
        clock.now.set(Instant.parse("2027-03-01T23:00:00Z"));       // 2 March, 08:00 in Tokyo; still 1 March in New York
        refused("STAY_IN_THE_PAST", () -> hold("gus", type(hotel("Asia/Tokyo"), 2, 0), 0, 1));
        assertThat(hold("gus", type(hotel("America/New_York"), 2, 0), 0, 1).status()).isEqualTo(Status.HELD);
    }

    // ---- time and money

    @Test void a_room_of_an_expired_hold_is_free_even_when_no_sweeper_runs() {
        RoomType t = type(1);
        Reservation old = hold("hanna", t, 4, 6);
        clock.advance(Duration.ofMinutes(9));
        refused("SOLD_OUT", () -> hold("ivo", t, 4, 5));
        clock.advance(Duration.ofMinutes(2));
        assertThat(hold("ivo", t, 4, 5).status()).isEqualTo(Status.HELD);
        assertThat(store.find(old.id()).orElseThrow().status()).isEqualTo(Status.EXPIRED);
        refused("HOLD_EXPIRED", () -> booking.confirm("hanna", old.id(), "pay_ok"));
    }

    @Test void paying_twice_is_one_payment() throws Exception {
        RoomType t = type(2);
        Reservation r = hold("jan", t, 4, 6);
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) tasks.add(() -> booking.confirm("jan", r.id(), "pay_ok"));
        assertThat(together(tasks)).containsOnly("ok");
        Reservation after = booking.get("jan", r.id());
        assertThat(after.status()).isEqualTo(Status.CONFIRMED);
        assertThat(after.attempt()).isEqualTo(1);
        assertThat(night(t, 4)).extracting(Night::held, Night::sold).containsExactly(0, 1);
    }

    @Test void a_declined_card_keeps_the_room_for_another_card() {
        RoomType t = type(1);
        Reservation r = hold("kai", t, 4, 6);
        clock.advance(Duration.ofSeconds(590));
        refused("PAYMENT_DECLINED", () -> booking.confirm("kai", r.id(), "pay_declined"));
        clock.advance(Duration.ofSeconds(60));
        booking.expireOverdue(1_000);
        assertThat(booking.get("kai", r.id()).status()).as("two more minutes were given").isEqualTo(Status.HELD);
        assertThat(booking.confirm("kai", r.id(), "pay_ok").attempt()).isEqualTo(2);
    }

    @Test void a_lost_answer_keeps_the_room_until_the_provider_tells_that_the_guest_paid() {
        RoomType t = type(1);
        Reservation r = hold("lea", t, 4, 6);
        assertThat(booking.confirm("lea", r.id(), "pay_lost").status()).isEqualTo(Status.PAYING);
        clock.advance(Duration.ofHours(1));
        booking.expireOverdue(1_000);
        refused("SOLD_OUT", () -> hold("max", t, 4, 5));
        refused("PAYMENT_RUNNING", () -> booking.cancel("lea", r.id()));
        booking.reconcile(1_000);
        assertThat(booking.get("lea", r.id()).status()).isEqualTo(Status.CONFIRMED);
        assertThat(night(t, 4)).extracting(Night::held, Night::sold).containsExactly(0, 1);
    }

    @Test void a_process_that_dies_after_the_charge_is_finished_by_another_one() {
        RoomType t = type(1);
        Reservation r = hold("nora", t, 4, 6);
        assertThatThrownBy(() -> booking.confirm("nora", r.id(), "pay_crash")).hasMessage("process killed");
        assertThat(booking.get("nora", r.id()).status()).isEqualTo(Status.PAYING);
        clock.advance(Duration.ofSeconds(21));
        assertThat(booking.reconcile(1_000)).isPositive();
        assertThat(booking.get("nora", r.id()).status()).isEqualTo(Status.CONFIRMED);
    }

    @Test void a_request_that_never_arrived_is_voided_and_the_guest_may_try_again() {
        RoomType t = type(1);
        Reservation r = hold("otto", t, 4, 6);
        booking.confirm("otto", r.id(), "pay_never");
        clock.advance(Duration.ofSeconds(21));
        booking.reconcile(1_000);
        assertThat(booking.get("otto", r.id()).status()).isEqualTo(Status.HELD);
        assertThat(payments.charge(r.id() + ":1", 1, "EUR", "pay_ok").outcome()).as("the late request is refused").isEqualTo(Payments.Outcome.VOIDED);
        assertThat(booking.confirm("otto", r.id(), "pay_ok").status()).isEqualTo(Status.CONFIRMED);
    }

    @Test void a_provider_that_is_down_costs_nobody_a_room_and_nobody_money() {
        RoomType t = type(1);
        Reservation r = hold("pia", t, 4, 6);
        payments.down = true;
        assertThat(booking.confirm("pia", r.id(), "pay_ok").status()).isEqualTo(Status.PAYING);
        clock.advance(Duration.ofMinutes(30));
        assertThat(booking.reconcile(1_000)).isZero();
        assertThat(night(t, 4).held()).isEqualTo(1);
        payments.down = false;
        booking.reconcile(1_000);
        assertThat(booking.get("pia", r.id()).status()).isEqualTo(Status.HELD);
        clock.advance(Duration.ofMinutes(3));
        booking.expireOverdue(1_000);
        assertThat(night(t, 4).held()).isZero();
    }

    @Test void cancelling_in_time_gives_everything_back_and_late_keeps_the_first_night() {
        RoomType t = type(5);
        Reservation early = booked("quinn", t, 10, 13), late = booked("quinn", t, 10, 13);
        assertThat(booking.cancel("quinn", early.id()).refundCents()).isEqualTo(30_000);
        clock.now.set(late.cancelBy().plusSeconds(1));
        assertThat(booking.cancel("quinn", late.id()).refundCents()).isEqualTo(20_000);
        assertThat(booking.cancel("quinn", late.id()).status()).as("again changes nothing").isEqualTo(Status.CANCELLED);
        payments.down = true;
        assertThat(booking.payRefunds(100)).as("the provider is down: the refund waits").isZero();
        payments.down = false;
        booking.payRefunds(100);
        booking.payRefunds(100);
        assertThat(payments.refunds).containsEntry(late.paymentKey(), 20_000L);
        assertThat(night(t, 10).sold()).isZero();
        assertThat(booking.get("quinn", late.id()).refundState()).isEqualTo("DONE");
    }

    @Test void nobody_sees_or_touches_a_strangers_reservation() {
        Reservation r = booked("rosa", type(2), 4, 6);
        refused("RESERVATION_NOT_FOUND", () -> booking.get("stranger", r.id()));
        refused("RESERVATION_NOT_FOUND", () -> booking.cancel("stranger", r.id()));
        refused("RESERVATION_NOT_FOUND", () -> booking.confirm("stranger", r.id(), "pay_ok"));
    }

    // ---- the front desk

    @Test void overbooking_sells_more_and_the_last_guest_is_walked_with_a_full_refund() {
        RoomType t = type(hotel("Europe/Berlin"), 10, 10);
        List<Reservation> all = new ArrayList<>();
        for (int i = 0; i < 11; i++) all.add(booked("over" + i, t, 0, 2));
        refused("SOLD_OUT", () -> hold("late", t, 0, 1));
        for (int i = 0; i < 10; i++) assertThat(desk.checkIn(all.get(i).id()).rooms()).hasSize(1);
        var last = desk.checkIn(all.get(10).id());
        assertThat(last.reservation().status()).isEqualTo(Status.WALKED);
        assertThat(last.reservation().refundCents()).isEqualTo(20_000);
        assertThat(night(t, 1).sold()).isEqualTo(10);
    }

    @Test void two_desks_never_give_out_the_same_room() throws Exception {
        RoomType t = type(8);
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) { Reservation r = booked("desk" + i, t, 0, 2); tasks.add(() -> desk.checkIn(r.id())); tasks.add(() -> desk.checkIn(r.id())); }
        assertThat(together(tasks)).containsOnly("ok");
        assertThat(db.sql("SELECT count(DISTINCT room_id) FROM room_assignments a JOIN rooms r ON r.id = a.room_id WHERE r.room_type_id = :t").param("t", t.id()).query(Integer.class).single()).isEqualTo(8);
    }

    @Test void the_database_refuses_two_stays_in_one_room() {
        RoomType t = type(1);
        Reservation r = booked("sven", t, 0, 3);
        desk.checkIn(r.id());
        long room = db.sql("SELECT id FROM rooms WHERE room_type_id = :t").param("t", t.id()).query(Long.class).single();
        assertThatThrownBy(() -> store.assign(r.id(), room, MON.plusDays(2), MON.plusDays(4))).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("one_guest_per_room");
        store.assign(r.id(), room, MON.plusDays(3), MON.plusDays(4));       // from the day of departure on, the room is free
    }

    @Test void leaving_early_puts_the_other_nights_back_on_sale() {
        RoomType t = type(1);
        Reservation r = booked("tess", t, 0, 5);
        desk.checkIn(r.id());
        clock.advance(Duration.ofDays(2));
        desk.checkOut(r.id());
        assertThat(night(t, 1).sold()).isEqualTo(1);
        assertThat(night(t, 2).sold()).isZero();
        assertThat(desk.checkIn(booked("uwe", t, 2, 4).id()).rooms()).hasSize(1);
    }

    @Test void a_guest_who_never_comes_loses_only_the_later_nights_and_only_after_the_hotels_day_ended() {
        RoomType t = type(hotel("America/New_York"), 1, 0);
        Reservation r = booked("vera", t, 0, 3);
        clock.now.set(Instant.parse("2027-03-02T10:59:00Z"));       // 05:59 in New York: she may still arrive
        desk.nightAudit(1000);
        assertThat(store.find(r.id()).orElseThrow().status()).isEqualTo(Status.CONFIRMED);
        clock.advance(Duration.ofMinutes(2));
        desk.nightAudit(1000);
        assertThat(store.find(r.id()).orElseThrow().status()).isEqualTo(Status.NO_SHOW);
        assertThat(night(t, 0).sold()).isEqualTo(1);
        assertThat(night(t, 1).sold()).isZero();
    }

    @Test void rooms_cannot_be_closed_below_what_is_sold() {
        RoomType t = type(5);
        booked("willa", t, 4, 5);
        booked("xaver", t, 4, 5);
        assertThatThrownBy(() -> catalogue.changeNights(t.id(), MON.plusDays(4), MON.plusDays(6), 1, 0, null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(catalogue.changeNights(t.id(), MON.plusDays(4), MON.plusDays(6), 2, 0, 15_000L)).isEqualTo(2);
        refused("SOLD_OUT", () -> hold("yann", t, 4, 5));
        assertThat(hold("yann", t, 5, 6).totalCents()).isEqualTo(15_000);
    }

    @Test void a_hotel_with_more_than_a_thousand_rooms_has_a_number_for_each() {
        RoomType t = type(1_200);
        assertThat(db.sql("SELECT count(DISTINCT number) FROM rooms WHERE room_type_id = :t").param("t", t.id()).query(Integer.class).single()).isEqualTo(1_200);
    }

    @Test void opening_nights_again_changes_nothing_that_is_sold() {
        Hotel h = hotel("Europe/Berlin");
        RoomType t = type(h, 5, 0);
        booked("zoe", t, 4, 5);
        clock.advance(Duration.ofDays(2));
        assertThat(catalogue.openNights(h, t, 60)).as("only the two new nights at the end").isEqualTo(2);
        assertThat(night(t, 4).sold()).isEqualTo(1);
    }

    // ---- search and its cache

    private SearchService.Results search(Hotel h, int from, int to) { return search.search(h.city(), new Stay(MON.plusDays(from), MON.plusDays(to)), 2, 1); }

    @Test void search_answers_from_the_cache_and_a_booking_removes_the_old_answer() {
        Hotel h = hotel("Europe/Berlin");
        RoomType t = type(h, 1, 0);
        assertThat(search(h, 4, 6)).satisfies(r -> { assertThat(r.results()).hasSize(1); assertThat(r.nightsFromCache()).isZero(); });
        assertThat(search(h, 4, 6).nightsFromCache()).isEqualTo(2);
        hold("aldo", t, 5, 6);
        assertThat(search(h, 4, 6)).satisfies(r -> { assertThat(r.results()).isEmpty(); assertThat(r.nightsFromCache()).isEqualTo(1); });
        assertThat(search(h, 4, 5).results()).hasSize(1);
    }

    @Test void a_wrong_cache_costs_a_refusal_but_never_a_room() {
        Hotel h = hotel("Europe/Berlin");
        RoomType t = type(h, 1, 0);
        search(h, 4, 5);
        db.sql("UPDATE room_nights SET sold = 0, sell_limit = 0 WHERE room_type_id = :t").param("t", t.id()).update();       // changed behind the back of the cache
        assertThat(search(h, 4, 5).results()).as("the old answer").hasSize(1);
        refused("SOLD_OUT", () -> hold("bibi", t, 4, 5));
        assertThat(search(h, 4, 5).results()).as("the refusal corrected the cache").isEmpty();
    }

    @Test void search_and_booking_go_on_without_redis() throws Exception {
        Hotel h = hotel("Europe/Berlin");
        RoomType t = type(h, 2, 0);
        REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            assertThat(search(h, 4, 6).results()).hasSize(1);
            assertThat(booked("cleo", t, 4, 6).status()).isEqualTo(Status.CONFIRMED);
            assertThat(search(h, 4, 6).results().getFirst().roomsLeft()).isEqualTo(1);
        } finally { REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec(); }
        Thread.sleep(2_100);       // the pause after a Redis failure is over, also for the tests that follow
        search(h, 4, 6);
        assertThat(search(h, 4, 6).nightsFromCache()).as("the cache is used again").isEqualTo(2);
    }

    // ---- over HTTP

    @Value("${local.server.port}") int port;
    @Autowired Tokens tokens;

    private HttpResponse<String> http(String method, String path, String token, String body, String key) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (key != null) b.header("Idempotency-Key", key);
        try (HttpClient c = HttpClient.newHttpClient()) { return c.send(b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()); }
    }

    private String token(String name, Role role) { return tokens.issue(new Caller(name, role)); }

    @Test void a_guest_books_over_http_and_the_repeated_request_says_so() throws Exception {
        RoomType t = type(1);
        String body = "{\"roomTypeId\":" + t.id() + ",\"checkIn\":\"2027-03-05\",\"checkOut\":\"2027-03-07\",\"guests\":2}", k = key(), me = token("greta", Role.GUEST);
        var made = http("POST", "/api/v1/reservations", me, body, k);
        assertThat(made.statusCode()).isEqualTo(201);
        assertThat(made.body()).contains("\"status\":\"HELD\"", "\"totalCents\":20000", "\"freeCancellationUntil\":\"2027-03-03T14:00:00Z\"");
        var again = http("POST", "/api/v1/reservations", me, body, k);
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(again.headers().firstValue("Idempotent-Replay")).contains("true");
        var full = http("POST", "/api/v1/reservations", token("hugo", Role.GUEST), body, key());
        assertThat(full.statusCode()).isEqualTo(409);
        assertThat(full.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(full.body()).contains("\"code\":\"SOLD_OUT\"", "\"fullNights\":[\"2027-03-05\",\"2027-03-06\"]");
    }

    @Test void doors_are_closed_for_those_without_the_right_token() throws Exception {
        assertThat(http("GET", "/api/v1/reservations", null, null, null).statusCode()).isEqualTo(401);
        assertThat(http("GET", "/api/v1/reservations", "made.up", null, null).statusCode()).isEqualTo(401);
        assertThat(http("GET", "/api/v1/staff/consistency", token("greta", Role.GUEST), null, null).statusCode()).isEqualTo(403);
        assertThat(http("GET", "/api/v1/staff/consistency", token("desk", Role.STAFF), null, null).statusCode()).isEqualTo(200);
        assertThat(http("POST", "/api/v1/dev/token", null, "{\"name\":\"x\",\"role\":\"STAFF\"}", null).statusCode()).as("development mode is off").isEqualTo(404);
    }

    @Test void nonsense_is_a_problem_document_and_not_a_server_error() throws Exception {
        String me = token("greta", Role.GUEST), staff = token("desk", Role.STAFF);
        assertThat(http("GET", "/api/v1/search?city=X&checkIn=tomorrow&checkOut=2027-03-07", null, null, null).statusCode()).isEqualTo(400);
        assertThat(http("GET", "/api/v1/reservations/not-an-id", me, null, null).statusCode()).isEqualTo(400);
        assertThat(http("POST", "/api/v1/reservations", me, "{\"roomTypeId\":1,\"price\":1}", key()).body()).contains("INVALID_REQUEST");
        assertThat(http("POST", "/api/v1/reservations", me, "{\"roomTypeId\":1}", key()).statusCode()).isIn(400, 404);
        assertThat(http("POST", "/api/v1/staff/hotels", staff, "{\"name\":\"A\",\"city\":\"B\",\"zone\":\"+02:00\",\"currency\":\"EUR\"}", null).body()).contains("offset");
        assertThat(http("GET", "/actuator/prometheus", null, null, null).body()).contains("hikaricp_connections");
    }

    // ---- events

    @Test void an_event_sent_twice_is_one_message() {
        Reservation r = booked("dina", type(2), 4, 6);
        while (relay.relay(500) > 0) { }
        // The relay died after sending and before its commit: the outbox still says "not sent".
        db.sql("UPDATE outbox SET published_at = NULL WHERE reservation = :r").param("r", r.id()).update();
        assertThat(relay.relay(500)).isEqualTo(1);
        for (int i = 0; i < 20; i++) mailer.poll(500, Duration.ofSeconds(60));
        assertThat(db.sql("SELECT subject FROM guest_messages WHERE guest = 'dina'").query(String.class).list()).containsExactly("Your stay from 2027-03-05 is confirmed");
    }

    @Test void a_refused_hold_leaves_no_trace() {
        RoomType t = type(1);
        hold("ed", t, 4, 5);
        String k = key();
        refused("SOLD_OUT", () -> booking.hold("finn", k, want(t, 4, 5)));
        assertThat(booking.all("finn")).isEmpty();
        assertThat(store.key("finn", k)).as("the key may be tried again").isEmpty();
    }
}
