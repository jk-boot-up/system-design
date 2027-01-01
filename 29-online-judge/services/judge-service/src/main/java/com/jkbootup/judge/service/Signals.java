package com.jkbootup.judge.service;

import java.sql.Connection;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Wakes up whoever waits in this process: runners for work, people for their verdict. PostgreSQL carries the signal between the nodes with LISTEN and NOTIFY.
 * A signal is only a hint. Every waiter also looks by itself now and then, so a lost one costs a moment and never a result.
 */
@Component
public class Signals implements SmartLifecycle {
    public static final String TASK = "judge_task", VERDICT = "judge_verdict";
    private static final Logger log = LoggerFactory.getLogger(Signals.class);

    private final DataSource source;
    private final Semaphore work = new Semaphore(0);
    private final Map<Long, Semaphore> verdicts = new ConcurrentHashMap<>();
    private volatile boolean running;
    private Thread listener;

    public Signals(DataSource source) { this.source = source; }

    public void awaitWork(Duration atMost) throws InterruptedException { work.tryAcquire(atMost.toMillis(), TimeUnit.MILLISECONDS); }

    /** Register before looking at the state, look, then wait: in this order no verdict can slip through between looking and waiting. */
    public Semaphore watch(long submission) { return verdicts.computeIfAbsent(submission, k -> new Semaphore(0)); }
    public void unwatch(long submission) { verdicts.remove(submission); }

    private void listen() {
        while (running) {
            try (Connection c = source.getConnection()) {
                try (var s = c.createStatement()) { s.execute("listen " + TASK + "; listen " + VERDICT); }
                PGConnection pg = c.unwrap(PGConnection.class);
                try {
                    while (running) {
                        PGNotification[] heard = pg.getNotifications(1000);
                        if (heard != null) for (PGNotification n : heard) hear(n);
                    }
                } finally {
                    try (var s = c.createStatement()) { s.execute("unlisten *"); }
                }
            } catch (Exception e) {
                if (!running) return;
                log.warn("signals interrupted, waiters look by themselves until the database is back: {}", e.getMessage());
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException stop) {
                    return;
                }
            }
        }
    }

    private void hear(PGNotification n) {
        if (n.getName().equals(TASK)) {
            if (work.availablePermits() < 64) work.release();   // one task, one runner awake; more permits than runners would only spin
        } else {
            Semaphore s = verdicts.get(Long.parseLong(n.getParameter()));
            if (s != null) s.release(1000);                     // everybody who watches this submission
        }
    }

    @Override public void start() {
        running = true;
        listener = Thread.ofPlatform().daemon().name("signals").start(this::listen);
    }
    @Override public void stop() {
        running = false;
        listener.interrupt();
    }
    @Override public boolean isRunning() { return running; }
}
