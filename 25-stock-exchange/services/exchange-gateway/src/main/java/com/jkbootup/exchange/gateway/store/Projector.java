package com.jkbootup.exchange.gateway.store;

import com.jkbootup.exchange.gateway.GatewayProperties;
import com.jkbootup.exchange.gateway.wire.EngineLink;
import com.jkbootup.exchange.gateway.wire.Wire;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Follows the feed on its own connection and at its own speed. A slow or missing database makes the history late; it does not slow down trading or the live book.
 */
@Component
public class Projector implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(Projector.class);
    private static final int BATCH = 5_000;

    private final Projection projection;
    private final GatewayProperties properties;
    private volatile boolean running;
    private volatile long next;
    private volatile EngineLink link;
    private Thread thread;

    public Projector(Projection projection, GatewayProperties properties, MeterRegistry metrics) {
        this.projection = projection;
        this.properties = properties;
        metrics.gauge("exchange.projector.next.event", this, p -> p.next);
    }

    @Override
    public void start() {
        running = true;
        thread = Thread.ofPlatform().name("projector").start(this::run);
    }

    private void run() {
        List<Wire.Event> batch = new ArrayList<>(BATCH);
        while (running) {
            try {
                next = projection.position();
                try (EngineLink l = EngineLink.open(properties.engines(), Wire.ROLE_FEED, next, properties.engineSecret())) {
                    link = l;
                    while (running) {
                        batch.clear();
                        do batch.add(l.read()); while (batch.size() < BATCH && !l.drained());
                        long after = projection.apply(batch);
                        next = after;
                        if (after != batch.getLast().seq() + 1) break;  // another gateway is ahead: join it at its place
                    }
                }
            } catch (IOException | RuntimeException e) {
                if (running) log.info("projection waits at event {}: {}", next, e.toString());
                pause(500);
            }
        }
    }

    /** Waits until the tables contain an event, so that a member can read what it just wrote. */
    public boolean reached(long event, long timeoutMillis) {
        long end = System.nanoTime() + timeoutMillis * 1_000_000;
        while (next <= event) {
            if (System.nanoTime() > end) return false;
            pause(2);
        }
        return true;
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void stop() {
        running = false;
        try {
            if (link != null) link.close();
            thread.join(3_000);
        } catch (IOException e) {
            log.debug("closing", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override public boolean isRunning() { return running; }
}
