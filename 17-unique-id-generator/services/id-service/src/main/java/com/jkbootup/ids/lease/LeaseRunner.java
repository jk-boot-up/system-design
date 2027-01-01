package com.jkbootup.ids.lease;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Calls the keeper: once before the web server opens, then regularly, and a last time after the web server has finished its requests.
 */
public class LeaseRunner implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(LeaseRunner.class);

    private final LeaseKeeper keeper;
    private final Duration every;
    private final MeterRegistry meters;
    private ScheduledExecutorService scheduler;

    public LeaseRunner(LeaseKeeper keeper, Duration every, MeterRegistry meters) {
        this.keeper = keeper;
        this.every = every;
        this.meters = meters;
    }

    @Override
    public void start() {
        step();
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "lease-keeper"));
        scheduler.scheduleWithFixedDelay(this::step, every.toMillis(), every.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void step() {
        String outcome;
        try {
            LeaseKeeper.Outcome o = keeper.tick();
            outcome = o.name().toLowerCase(java.util.Locale.ROOT);
            if (o != LeaseKeeper.Outcome.RENEWED) log.warn("lease {}", outcome);
        } catch (RuntimeException e) {
            outcome = "store_unreachable";
            log.warn("lease not renewed, the reserved window stays in use: {}", e.getMessage());
        }
        meters.counter("ids.lease.steps", "outcome", outcome).increment();
    }

    @Override
    public void stop() {
        scheduler.shutdown();
        try {
            scheduler.awaitTermination(5, TimeUnit.SECONDS);
            keeper.stop();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("worker number not given back; it becomes free when its window ends: {}", e.getMessage());
        }
        scheduler = null;
    }

    @Override
    public boolean isRunning() {
        return scheduler != null;
    }

    /** Below the web server's phase: starts before it and stops after it. */
    @Override
    public int getPhase() {
        return 0;
    }
}
