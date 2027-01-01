package com.jkbootup.exchange.gateway.wire;

import com.jkbootup.exchange.gateway.GatewayProperties;
import com.jkbootup.exchange.gateway.store.Projection;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Timeout(30)
class WireTest {
    private static final Wire.Command ORDER = new Wire.Command(Wire.NEW, 7, 42, 0, true, Wire.Kind.LIMIT, 10_000, 5, 0, 0);

    private static EngineGateway gateway(FakeEngine... engines) {
        Projection p = mock(Projection.class);
        when(p.loadBooks(any())).thenReturn(1L);
        EngineGateway g = new EngineGateway(new GatewayProperties(java.util.Arrays.stream(engines).map(FakeEngine::address).toList(), "e".repeat(32), "t".repeat(32), false, Duration.ofMillis(1_500)),
                p, new SimpleMeterRegistry());
        g.start();
        return g;
    }

    @Test
    void anEventSurvivesTheTripAndDamageIsNoticed() {
        Wire.Event e = Events.trade(9, 4, 4, 1, 0, 2, 3, 7, false, 10_050, 20);
        byte[] b = Events.bytes(e);
        assertThat(Wire.Event.of(b)).isEqualTo(e);
        b[50] ^= 4;
        assertThatThrownBy(() -> Wire.Event.of(b)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theOutcomeOfACommandIsAllItsEvents() {
        Answers a = new Answers();
        CompletableFuture<Answers.Outcome> f = a.expect(ORDER);
        a.on(Events.accepted(1, 3, 7, 42, true, 10_000, 5, false));
        a.on(Events.trade(2, 3, 3, 7, 0, 1, 9, 0, true, 10_000, 5));
        assertThat(f).isNotDone();
        a.on(Events.level(3, 3, false, 10_000, 0, 0));
        assertThat(f.join().events()).hasSize(3);
        assertThat(a.size()).isZero();
    }

    @Test
    void theSameRequestTwiceAtOnceIsRefusedTheSecondTime() {
        Answers a = new Answers();
        assertThat(a.expect(ORDER)).isNotNull();
        assertThat(a.expect(ORDER)).isNull();
    }

    @Test
    void aRefusedCancelFindsItsRequestByTheOrder() {
        Answers a = new Answers();
        var f = a.expect(new Wire.Command(Wire.CANCEL, 7, 0, 0, true, null, 0, 0, 77, 0));
        a.on(Events.of(1, 5, Wire.REJECTED, 77, 8, 0, 0, 0, 9, 1));
        assertThat(f).as("the same order number, but another member").isNotDone();
        a.on(Events.of(2, 6, Wire.REJECTED, 77, 7, 0, 0, 0, 9, 1));
        assertThat(f).isDone();
    }

    @Test
    void aFeedThatStartsInTheMiddleOfACommandDoesNotMixTwoCommands() {
        Answers a = new Answers();
        var f = a.expect(ORDER);
        a.on(Events.trade(5, 2, 2, 1, 3, 1, 9, 0, true, 10_000, 5));
        a.on(Events.accepted(6, 3, 7, 42, true, 10_000, 5, true));
        assertThat(f.join().events()).hasSize(1);
    }

    @Test
    void theGatewayFindsTheLeaderByItself() throws Exception {
        List<Wire.Event> history = new CopyOnWriteArrayList<>();
        try (FakeEngine standby = new FakeEngine(false, history); FakeEngine leader = new FakeEngine(true, history)) {
            EngineGateway g = gateway(standby, leader);
            var answer = CompletableFuture.supplyAsync(() -> g.ask(ORDER));
            assertThat(leader.commands.poll(5, TimeUnit.SECONDS).getInt(36)).isEqualTo(42);
            history.add(Events.accepted(1, 1, 7, 42, true, 10_000, 5, false));
            history.add(Events.level(2, 1, true, 10_000, 5, 1));
            assertThat(answer.join().first().orderId()).isEqualTo(1);
            assertThat(g.book(0, 5).bids()).hasSize(1);
            g.stop();
        }
    }

    @Test
    void anUnansweredOrderIsSentToTheNextLeaderAndTheCallerNoticesNothing() throws Exception {
        List<Wire.Event> history = new CopyOnWriteArrayList<>();
        FakeEngine first = new FakeEngine(true, history);
        try (first; FakeEngine second = new FakeEngine(false, history)) {
            EngineGateway g = gateway(first, second);
            var answer = CompletableFuture.supplyAsync(() -> g.ask(ORDER));
            assertThat(first.commands.poll(5, TimeUnit.SECONDS)).isNotNull();
            second.leads = true;
            first.close();
            assertThat(second.commands.poll(5, TimeUnit.SECONDS).getInt(36)).isEqualTo(42);
            history.add(Events.accepted(1, 1, 7, 42, true, 10_000, 5, true));
            assertThat(answer.join().first().type()).isEqualTo(Wire.ACCEPTED);
            g.stop();
        }
    }

    @Test
    void withoutAnAnswerTheOutcomeIsCalledUnknownAndNotFailed() throws Exception {
        try (FakeEngine silent = new FakeEngine(true, new CopyOnWriteArrayList<>())) {
            EngineGateway g = gateway(silent);
            assertThatThrownBy(() -> g.ask(ORDER)).isInstanceOf(EngineGateway.UnknownOutcomeException.class);
            g.stop();
        }
    }
}
