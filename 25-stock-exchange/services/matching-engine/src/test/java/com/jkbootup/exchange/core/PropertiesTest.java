package com.jkbootup.exchange.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import static com.jkbootup.exchange.core.Rules.*;
import static org.assertj.core.api.Assertions.assertThat;

/** What must hold for any commands, tried with long random streams from fixed seeds. */
class PropertiesTest {

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 5, 8, 13, 21, 34})
    void theFastEngineSaysExactlyWhatThePlainOneSays(long seed) {
        MatchingEngine fast = new MatchingEngine(Flow.SMALL);
        CollectionsExchange plain = new CollectionsExchange(Flow.SMALL);
        Flow flow = new Flow(seed, Flow.SMALL);
        int trades = 0;
        for (int i = 0; i < 60_000; i++) {
            Command c = flow.next(Flow.ACCOUNTS), copy = new Command();
            copy.copyFrom(c);
            List<String> a = new ArrayList<>(), b = new ArrayList<>();
            fast.apply(c, e -> { e.flags &= ~Event.LAST; a.add(CollectionsExchange.text(e)); });
            plain.apply(copy, b);
            assertThat(a).as("command %d of seed %d", i, seed).isEqualTo(b);
            trades += (int) a.stream().filter(s -> s.startsWith("trade")).count();
        }
        for (int a = 1; a <= Flow.ACCOUNTS; a++) {
            assertThat(fast.cash(a)).isEqualTo(plain.cash(a));
            assertThat(fast.cashReserved(a)).isEqualTo(plain.cashHeld(a));
            assertThat(fast.shares(a, 0)).isEqualTo(plain.shares(a, 0));
        }
        assertThat(trades).as("the stream must be worth the comparison").isGreaterThan(2_000);
    }

    @ParameterizedTest
    @ValueSource(longs = {4, 9, 16})
    void moneyAndSharesAreNeverMadeOrLostAndNoBookIsEverCrossed(long seed) {
        MatchingEngine m = new MatchingEngine(Flow.SMALL);
        Flow flow = new Flow(seed, Flow.SMALL);
        for (int i = 0; i < 80_000; i++) {
            m.apply(flow.next(Flow.ACCOUNTS), e -> {});
            for (int s = 0; s < 2; s++) {
                if (m.bestBid(s) != -1 && m.bestAsk(s) != -1) assertThat(m.bestBid(s)).isLessThan(m.bestAsk(s));
            }
            if (i < 36 || i % 500 != 0) continue;
            long cash = 0, shares = 0;
            for (int a = 1; a <= Flow.ACCOUNTS; a++) {
                assertThat(m.cashReserved(a)).isBetween(0L, m.cash(a));
                assertThat(m.sharesReserved(a, 0)).isBetween(0L, m.shares(a, 0));
                cash += m.cash(a);
                shares += m.shares(a, 0);
            }
            assertThat(cash).isEqualTo(Flow.ACCOUNTS * 2_000_000L);
            assertThat(shares).isEqualTo(Flow.ACCOUNTS * 1_000L);
        }
    }

    @Test
    void replayGivesTheSameStateAndTheSameWords() {
        MatchingEngine a = new MatchingEngine(Flow.SMALL), b = new MatchingEngine(Flow.SMALL);
        Flow x = new Flow(99, Flow.SMALL), y = new Flow(99, Flow.SMALL);
        for (int i = 0; i < 50_000; i++) a.apply(x.next(Flow.ACCOUNTS), e -> {});
        for (int i = 0; i < 50_000; i++) b.apply(y.next(Flow.ACCOUNTS), e -> {});
        assertThat(b.digest()).isEqualTo(a.digest());
        assertThat(b.stateHash()).isEqualTo(a.stateHash());
    }

    @Test
    void aSnapshotInTheMiddleChangesNothingAfterwards() throws IOException {
        MatchingEngine whole = new MatchingEngine(Flow.SMALL), before = new MatchingEngine(Flow.SMALL);
        Flow x = new Flow(5, Flow.SMALL), y = new Flow(5, Flow.SMALL);
        for (int i = 0; i < 40_000; i++) whole.apply(x.next(Flow.ACCOUNTS), e -> {});
        for (int i = 0; i < 17_351; i++) before.apply(y.next(Flow.ACCOUNTS), e -> {});
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        before.write(new DataOutputStream(bytes));
        MatchingEngine after = MatchingEngine.read(Flow.SMALL, new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        assertThat(after.stateHash()).isEqualTo(before.stateHash());
        for (int i = 17_351; i < 40_000; i++) after.apply(y.next(Flow.ACCOUNTS), e -> {});
        assertThat(after.digest()).isEqualTo(whole.digest());
        assertThat(after.stateHash()).isEqualTo(whole.stateHash());
    }

    /** Why the sequencer writes the time into the command: an engine that looked at its own clock would drift away from its twin. */
    @Test
    void theDigestNoticesOneNanosecondOfDifference() {
        MatchingEngine a = new MatchingEngine(Flow.SMALL), b = new MatchingEngine(Flow.SMALL);
        Command c = Command.deposit(1, -1, CASH, 5);
        c.seq = 1;
        c.ts = 1_000;
        a.apply(c, e -> {});
        c.ts = 1_001;
        b.apply(c, e -> {});
        assertThat(a.digest()).isNotEqualTo(b.digest());
    }

    @Test
    void everyCommandEndsWithExactlyOneLastEventAndEventsHaveNoGaps() {
        MatchingEngine m = new MatchingEngine(Flow.SMALL);
        Flow flow = new Flow(3, Flow.SMALL);
        long[] next = {1};
        int[] lasts = {0};
        for (int i = 1; i <= 20_000; i++) {
            m.apply(flow.next(Flow.ACCOUNTS), e -> {
                assertThat(e.eventSeq).isEqualTo(next[0]++);
                if (e.last()) lasts[0]++;
            });
            assertThat(lasts[0]).isEqualTo(i);
        }
    }

    @Test
    void tradingMakesNoGarbage() {
        MatchingEngine m = new MatchingEngine(Flow.SMALL);
        Flow flow = new Flow(77, Flow.SMALL);
        Command[] commands = new Command[200_000];
        for (int i = 0; i < commands.length; i++) commands[i] = flow.next(Flow.ACCOUNTS);
        long[] events = {0};
        EventSink sink = e -> events[0]++;
        for (int i = 0; i < 100_000; i++) m.apply(commands[i], sink);
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long id = Thread.currentThread().threadId(), before = bean.getThreadAllocatedBytes(id);
        for (int i = 100_000; i < 200_000; i++) m.apply(commands[i], sink);
        long bytes = bean.getThreadAllocatedBytes(id) - before;
        assertThat(bytes).as("bytes for 100,000 commands").isLessThan(1_000);
    }

    @Test
    void anotherRuleBookHasAnotherFingerprint() {
        Rules r = Flow.SMALL;
        Rules other = new Rules(r.instruments(), r.maxAccounts(), r.maxOpenOrders(), r.dedupWindow(), r.maxQuantity(), r.maxNotional(), 11, r.haltPercent(), r.haltWindowNanos());
        assertThat(other.fingerprint()).isNotEqualTo(r.fingerprint());
    }
}
