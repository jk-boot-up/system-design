package com.jkbootup.notify.delivery;

import com.jkbootup.notify.NotifyProperties;
import com.jkbootup.notify.core.Backoff;
import com.jkbootup.notify.core.Channel;
import com.jkbootup.notify.delivery.Records.Delivery;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Takes due deliveries from the queue table and hands them to the channel providers. Semantics: <b>at least once</b>. A worker that dies
 * mid-send loses its lease and another worker re-sends; providers receive the delivery id so they can de-duplicate. Retryable failures
 * are rescheduled with exponential backoff and full jitter; after {@code maxAttempts} the delivery is parked as DEAD for an operator.
 */
@Component
public class Dispatcher {
    private static final Logger log = LoggerFactory.getLogger(Dispatcher.class);

    private final Store store;
    private final Map<Channel, ChannelProvider> providers = new EnumMap<>(Channel.class);
    private final NotifyProperties props;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final RandomGenerator random = RandomGenerator.getDefault();

    public Dispatcher(Store store, List<ChannelProvider> all, NotifyProperties props, Clock clock, MeterRegistry metrics) {
        this.store = store;
        this.props = props;
        this.clock = clock;
        this.metrics = metrics;
        for (Channel c : Channel.values()) {
            List<ChannelProvider> forChannel = all.stream().filter(p -> p.channel() == c).toList();
            if (!forChannel.isEmpty()) providers.put(c, forChannel.size() == 1 ? forChannel.get(0) : new FailoverProvider(c, forChannel));
        }
    }

    @Scheduled(fixedDelayString = "${notify.poll-interval}")
    void poll() {
        if (props.dispatcherEnabled()) runOnce();
    }

    /** One polling round; public so tests can drive it deterministically. @return deliveries handled */
    public int runOnce() {
        var now = clock.instant();
        List<Delivery> batch = store.claim(now, now.plus(props.lease()), props.batchSize());
        try (var scope = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            batch.forEach(d -> scope.submit(() -> handle(d)));
        }
        return batch.size();
    }

    private void handle(Delivery d) {
        ChannelProvider provider = providers.get(d.channel());
        try {
            if (provider == null) throw new ChannelProvider.PermanentException("no provider configured for " + d.channel());
            String id = provider.send(new ChannelProvider.Message(d.id(), d.channel(), d.address(), d.subject(), d.body()));
            store.markSent(d.id(), provider.name(), id, clock.instant());
            metrics.counter("notify.deliveries", "channel", d.channel().name(), "result", "sent").increment();
        } catch (ChannelProvider.PermanentException e) {
            store.finish(d.id(), "FAILED", e.getMessage());
            metrics.counter("notify.deliveries", "channel", d.channel().name(), "result", "failed").increment();
        } catch (ChannelProvider.RetryableException e) {
            if (d.attempts() >= props.maxAttempts()) {
                store.finish(d.id(), "DEAD", "gave up after " + d.attempts() + " attempts: " + e.getMessage());
                metrics.counter("notify.deliveries", "channel", d.channel().name(), "result", "dead").increment();
                log.warn("delivery {} is dead: {}", d.id(), e.getMessage());
            } else {
                var delay = Backoff.delay(d.attempts(), props.backoffBase(), props.backoffCap(), random);
                store.reschedule(d.id(), clock.instant().plus(delay), e.getMessage());
                metrics.counter("notify.deliveries", "channel", d.channel().name(), "result", "retry").increment();
            }
        } catch (RuntimeException e) {
            // An unexpected bug in a provider: treat as retryable so the delivery is not lost, but the attempt budget still bounds it.
            log.error("delivery {} crashed the provider", d.id(), e);
            if (d.attempts() >= props.maxAttempts()) store.finish(d.id(), "DEAD", "crashed: " + e);
            else store.reschedule(d.id(), clock.instant().plus(Backoff.delay(d.attempts(), props.backoffBase(), props.backoffCap(), random)), "crashed: " + e);
        }
    }
}
