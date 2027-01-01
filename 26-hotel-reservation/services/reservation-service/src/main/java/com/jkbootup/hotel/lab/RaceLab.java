package com.jkbootup.hotel.lab;

import com.jkbootup.hotel.inventory.NightCounters;
import com.jkbootup.hotel.inventory.NightCounters.Moved;
import com.jkbootup.hotel.inventory.NightCounters.SoldOut;
import com.jkbootup.hotel.inventory.Strategy;
import java.sql.Date;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Lets many guests run for a few rooms with a chosen strategy, on tables of its own, and counts who believes to have a room. */
@Component
public class RaceLab {
    /**
     * @param promised guests who were told "you have a room"
     * @param counter  what the night's counter says afterwards; with a lost update it is smaller than {@code promised}
     * @param oversold promised rooms that do not exist
     */
    public record Result(Strategy strategy, int rooms, int racers, int nights, int promised, int counter, int oversold, int refused, int gaveUp, int retries, long millis, long perSecond, double p50Millis, double p99Millis) {}

    private static final int AT_ONCE = 8;       // leaves connections of the pool for the rest of the node
    private static final int TRIES = 60;
    private static final LocalDate FIRST_NIGHT = LocalDate.of(2030, 6, 1);

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final NightCounters counters;

    RaceLab(JdbcTemplate db, TransactionTemplate tx) { this.db = db; this.tx = tx; this.counters = new NightCounters(db, NightCounters.LAB); }

    public Result race(Strategy strategy, int rooms, int racers, int nights) throws InterruptedException {
        long run = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        List<LocalDate> stay = FIRST_NIGHT.datesUntil(FIRST_NIGHT.plusDays(nights)).toList();
        db.batchUpdate("INSERT INTO lab_nights (room_type_id, night, total, sell_limit, price_cents) VALUES (?, ?, ?, ?, 10000)", stay, nights, (ps, n) -> { ps.setLong(1, run); ps.setDate(2, Date.valueOf(n)); ps.setInt(3, rooms); ps.setInt(4, rooms); });
        AtomicInteger refused = new AtomicInteger(), gaveUp = new AtomicInteger(), retries = new AtomicInteger();
        long[] nanos = new long[racers];
        CountDownLatch start = new CountDownLatch(1);
        Semaphore door = new Semaphore(AT_ONCE);
        long began;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < racers; i++) {
                int racer = i;
                pool.submit(() -> {
                    start.await();
                    door.acquire();
                    long t = System.nanoTime();
                    try { one(strategy, run, racer, stay, refused, gaveUp, retries); } finally { nanos[racer] = System.nanoTime() - t; door.release(); }
                    return null;
                });
            }
            began = System.nanoTime();
            start.countDown();
        }       // close waits for every racer
        long millis = Math.max(1, (System.nanoTime() - began) / 1_000_000);
        try {
            int promised = db.queryForObject("SELECT count(*) FROM lab_claims WHERE run = ?", Integer.class, run);
            int counter = db.queryForObject("SELECT max(held) FROM lab_nights WHERE room_type_id = ?", Integer.class, run);
            Arrays.sort(nanos);
            return new Result(strategy, rooms, racers, nights, promised, counter, Math.max(0, promised - rooms), refused.get(), gaveUp.get(), retries.get(), millis, racers * 1000L / millis, nanos[racers / 2] / 1e6, nanos[(int) (racers * 0.99)] / 1e6);
        } finally {
            db.update("DELETE FROM lab_claims WHERE run = ?", run);
            db.update("DELETE FROM lab_nights WHERE room_type_id = ?", run);
        }
    }

    private void one(Strategy strategy, long run, int racer, List<LocalDate> stay, AtomicInteger refused, AtomicInteger gaveUp, AtomicInteger retries) throws InterruptedException {
        for (int attempt = 1; attempt <= TRIES; attempt++) {
            try {
                tx.executeWithoutResult(s -> {
                    db.update("INSERT INTO lab_claims VALUES (?, ?)", run, racer);
                    counters.take(strategy, run, stay, 1);
                });
                return;
            } catch (SoldOut e) { refused.incrementAndGet(); return; }
            catch (Moved e) { retries.incrementAndGet(); Thread.sleep(ThreadLocalRandom.current().nextLong(1, 4L << Math.min(attempt, 4))); }
        }
        gaveUp.incrementAndGet();
    }
}
