package com.jkbootup.hotel.booking;

import com.jkbootup.hotel.HotelProperties;
import com.jkbootup.hotel.events.EventRelay;
import com.jkbootup.hotel.events.GuestMailer;
import com.jkbootup.hotel.store.Catalogue;
import com.jkbootup.hotel.store.Reservations;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every node runs every job. None of them needs a leader: each change looks again under a row lock, so two nodes doing the same work do it once. */
@Component
@ConditionalOnProperty(name = "hotel.jobs-enabled", havingValue = "true")
class Jobs {
    private static final Logger log = LoggerFactory.getLogger(Jobs.class);
    private final BookingService booking;
    private final FrontDesk desk;
    private final EventRelay relay;
    private final GuestMailer mailer;
    private final Catalogue catalogue;
    private final Reservations store;
    private final HotelProperties props;
    private final JdbcClient db;
    private final Clock clock;
    private final AtomicLong drift = new AtomicLong(), waitingPayments = new AtomicLong(), outboxAge = new AtomicLong();

    Jobs(BookingService booking, FrontDesk desk, EventRelay relay, GuestMailer mailer, Catalogue catalogue, Reservations store, HotelProperties props, JdbcClient db, Clock clock, MeterRegistry metrics) {
        this.booking = booking;
        this.desk = desk;
        this.relay = relay;
        this.mailer = mailer;
        this.catalogue = catalogue;
        this.store = store;
        this.props = props;
        this.db = db;
        this.clock = clock;
        Gauge.builder("hotel.inventory.drift", drift, AtomicLong::get).description("future nights whose counters differ from the reservations; must be 0").register(metrics);
        Gauge.builder("hotel.payments.waiting", waitingPayments, AtomicLong::get).description("payments without an answer past their window").register(metrics);
        Gauge.builder("hotel.outbox.age.seconds", outboxAge, AtomicLong::get).description("age of the oldest event that was not sent").register(metrics);
    }

    @Scheduled(fixedDelayString = "PT2S") void expire() { run("expire", () -> booking.expireOverdue(200)); }

    @Scheduled(fixedDelayString = "PT3S") void reconcile() { run("reconcile", () -> booking.reconcile(50)); }

    @Scheduled(fixedDelayString = "PT3S") void refunds() { run("refunds", () -> booking.payRefunds(50)); }

    @Scheduled(fixedDelayString = "PT1S") void events() { run("events", () -> { relay.relay(200); mailer.poll(200, Duration.ofSeconds(60)); }); }

    @Scheduled(fixedDelayString = "PT5M") void nightAudit() { run("night audit", () -> desk.nightAudit(500)); }

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT6H") void openNights() { run("open nights", () -> catalogue.all().forEach(o -> catalogue.openNights(o.hotel(), o.roomType(), props.horizonDays()))); }

    @Scheduled(initialDelayString = "PT20S", fixedDelayString = "PT60S") void audit() {
        run("audit", () -> {
            drift.set(store.drift(clock.instant()).size());
            waitingPayments.set(db.sql("SELECT count(*) FROM reservations WHERE status = 'PAYING' AND expires_at < :n").param("n", Timestamp.from(clock.instant().minusSeconds(30))).query(Long.class).single());
            outboxAge.set(db.sql("SELECT COALESCE(extract(epoch FROM CAST(:n AS timestamptz) - min(created_at)), 0)::bigint FROM outbox WHERE published_at IS NULL").param("n", Timestamp.from(clock.instant())).query(Long.class).single());
            db.sql("DELETE FROM idempotency_keys WHERE created_at < :n").param("n", Timestamp.from(clock.instant().minus(Duration.ofDays(2)))).update();
            if (drift.get() > 0) log.error("inventory drift on {} nights", drift.get());
        });
    }

    /** A job that throws must not end the schedule: the next run tries again. */
    private static void run(String name, Runnable job) {
        try { job.run(); } catch (RuntimeException e) { log.warn("job '{}' failed and will run again: {}", name, e.toString()); }
    }
}
