package com.jkbootup.exchange.gateway.wire;

import com.jkbootup.exchange.gateway.GatewayProperties;
import com.jkbootup.exchange.gateway.core.Instruments;
import com.jkbootup.exchange.gateway.core.PublicBook;
import com.jkbootup.exchange.gateway.store.Projection;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Sends commands to the leading engine, hears every event, and keeps the public books in memory. */
@Component("engine")
public class EngineGateway implements SmartLifecycle, HealthIndicator {
    private static final Logger log = LoggerFactory.getLogger(EngineGateway.class);
    private static final int RECENT = 50;

    public record PublicTrade(long event, long atMillis, int price, int quantity, boolean buy) {}

    /** The time ran out. The order may or may not have been taken; only the same client order id can tell. */
    public static final class UnknownOutcomeException extends RuntimeException {}
    public static final class InFlightException extends RuntimeException {}

    private final GatewayProperties properties;
    private final Projection projection;
    private final Answers answers = new Answers();
    private final List<PublicBook> books = new ArrayList<>();
    private final List<Deque<PublicTrade>> recent = new ArrayList<>();
    private volatile boolean running;
    private volatile boolean hearing;
    private volatile long nextEvent;
    private EngineLink orders;
    private volatile EngineLink feed;
    private Thread listener;

    public EngineGateway(GatewayProperties properties, Projection projection, MeterRegistry metrics) {
        this.properties = properties;
        this.projection = projection;
        for (var i : Instruments.ALL) {
            books.add(new PublicBook(i.listingPrice()));
            recent.add(new ArrayDeque<>());
        }
        metrics.gauge("exchange.gateway.unanswered", answers, Answers::size);
        metrics.gauge("exchange.gateway.hearing", this, g -> g.hearing ? 1 : 0);
        metrics.gauge("exchange.gateway.next.event", this, g -> g.nextEvent);
    }

    @Override
    public void start() {
        running = true;
        nextEvent = projection.loadBooks(books);                        // the books and the position belong to one moment
        listener = Thread.ofPlatform().name("live-feed").start(this::listen);
    }

    private void listen() {
        while (running) {
            try (EngineLink link = EngineLink.open(properties.engines(), Wire.ROLE_FEED, nextEvent, properties.engineSecret())) {
                feed = link;
                hearing = true;
                log.info("following the event feed from {}", nextEvent);
                resend();
                while (running) {
                    Wire.Event e = link.read();
                    show(e);
                    answers.on(e);
                    nextEvent = e.seq() + 1;
                }
            } catch (IOException | RuntimeException e) {
                if (hearing && running) log.warn("the event feed broke: {}", e.toString());
                hearing = false;
                pause();
            }
        }
    }

    private void show(Wire.Event e) {
        if (e.symbol() < 0 || e.symbol() >= books.size()) return;
        PublicBook b = books.get(e.symbol());
        switch (e.type()) {
            case Wire.LEVEL -> b.level(e.seq(), e.buy(), e.price(), e.quantity(), e.remaining());
            case Wire.TRADE -> {
                b.traded(e.seq(), e.price());
                Deque<PublicTrade> d = recent.get(e.symbol());
                synchronized (d) {
                    d.addLast(new PublicTrade(e.seq(), e.ts() / 1_000_000, e.price(), e.quantity(), e.buy()));
                    if (d.size() > RECENT) d.removeFirst();
                }
            }
            case Wire.HALTED -> b.halted(true);
            case Wire.RESUMED -> b.halted(false);
            default -> { }
        }
    }

    public PublicBook.View book(int symbol, int depth) {
        return books.get(symbol).view(depth);
    }

    public List<PublicTrade> tradesAfter(int symbol, long event) {
        Deque<PublicTrade> d = recent.get(symbol);
        synchronized (d) {
            return d.stream().filter(t -> t.event() > event).toList();
        }
    }

    // ---------------------------------------------------------------- commands

    public Answers.Outcome ask(Wire.Command c) {
        CompletableFuture<Answers.Outcome> f = answers.expect(c);
        if (f == null) throw new InFlightException();
        try {
            try {
                send(c);
            } catch (IOException e) {
                // The leader is gone. The command stays in the list, and the listener sends it to the next one.
                log.info("command waits for a leader: {}", e.getMessage());
            }
            return f.get(properties.answerTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException | ExecutionException e) {
            hangUp();                                                   // a silent line looks like an idle one; a fresh connection finds out
            throw new UnknownOutcomeException();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UnknownOutcomeException();
        } finally {
            answers.forget(c);
        }
    }

    private synchronized void send(Wire.Command c) throws IOException {
        if (orders == null) orders = EngineLink.open(properties.engines(), Wire.ROLE_GATEWAY, 0, properties.engineSecret());
        try {
            orders.send(c);
        } catch (IOException e) {
            closeOrders();
            throw e;
        }
    }

    private synchronized void closeOrders() {
        if (orders == null) return;
        try {
            orders.close();
        } catch (IOException ignored) {
            // it is gone either way
        }
        orders = null;
    }

    private void resend() throws IOException {
        closeOrders();
        for (Wire.Command c : answers.unanswered()) send(c);
    }

    private void hangUp() {
        EngineLink link = feed;
        try {
            if (link != null) link.close();
        } catch (IOException ignored) {
            // it is gone either way
        }
    }

    private static void pause() {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void stop() {
        running = false;
        hangUp();
        closeOrders();
        try {
            listener.join(3_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override public boolean isRunning() { return running; }
    @Override public Health health() { return (hearing ? Health.up() : Health.down()).withDetail("nextEvent", nextEvent).build(); }
}
