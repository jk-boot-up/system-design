package com.jkbootup.proximity.friends.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.jkbootup.proximity.friends.core.Geo.Spot;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** The gate before the bus, the outbox after it, and the book of subscriptions between them. */
class FlowTest {
    private static final double METRE = 1 / 111_195.0;

    @Test
    void theGateStopsWhatIsTooSoonOrNoMoveButLetsTheHeartbeatPass() {
        UpdateGate gate = new UpdateGate(1_000, 10, 30_000);
        assertThat(gate.pass(new Spot(0, 0), 0)).isTrue();
        assertThat(gate.pass(new Spot(500 * METRE, 0), 999)).isFalse();
        assertThat(gate.pass(new Spot(500 * METRE, 0), 1_000)).isTrue();
        assertThat(gate.pass(new Spot(509 * METRE, 0), 5_000)).isFalse();
        assertThat(gate.pass(new Spot(511 * METRE, 0), 5_000)).isTrue();
        assertThat(gate.pass(new Spot(511 * METRE, 0), 34_999)).isFalse();
        assertThat(gate.pass(new Spot(511 * METRE, 0), 35_000)).isTrue();
    }

    @Test
    void slowSmallStepsAddUpAndPass() {
        UpdateGate gate = new UpdateGate(1_000, 10, 1_000_000);
        int passed = 0;
        for (int i = 0; i <= 100; i++) if (gate.pass(new Spot(i * METRE, 0), i * 1_000L)) passed++;       // one metre each second
        assertThat(passed).isBetween(9, 11);
    }

    @Test
    void afterAFailureTheNextPositionPasses() {
        UpdateGate gate = new UpdateGate(1_000, 10, 30_000);
        gate.pass(new Spot(0, 0), 0);
        gate.forget();
        assertThat(gate.pass(new Spot(0, 0), 1)).isTrue();
    }

    @Test
    void theOutboxKeepsTheNewestMessageForEachFriendInTheOldOrder() throws Exception {
        Outbox box = new Outbox();
        assertThat(box.offer("a", "a1")).isFalse();
        box.offer("b", "b1");
        assertThat(box.offer("a", "a2")).isTrue();
        assertThat(box.size()).isEqualTo(2);
        assertThat(List.of(box.take(), box.take())).containsExactly("a2", "b1");
    }

    @Test
    void aPhoneInATunnelHoldsOneMessageForEachFriendHoweverLongTheTunnelIs() {
        Outbox box = new Outbox();
        for (int i = 0; i < 100_000; i++) box.offer("friend" + i % 40, "position " + i);
        assertThat(box.size()).isEqualTo(40);
    }

    @Test @Timeout(20)
    void theLastMessageOfEachKeyAlwaysArrives() throws Exception {
        Outbox box = new Outbox();
        int keys = 20, rounds = 5_000;
        try (var pool = Executors.newFixedThreadPool(3)) {
            Future<java.util.Map<String, String>> reader = pool.submit(() -> {
                java.util.Map<String, String> seen = new java.util.HashMap<>();
                for (String m = box.take(); m != null; m = box.take()) {
                    if (m.equals("end")) break;
                    String[] p = m.split(":");
                    assertThat(Integer.parseInt(p[1])).isGreaterThan(Integer.parseInt(seen.getOrDefault(p[0], "-1")));     // never backwards
                    seen.put(p[0], p[1]);
                }
                return seen;
            });
            for (int i = 0; i < rounds; i++) for (int k = 0; k < keys; k++) box.offer("k" + k, "k" + k + ":" + i);
            box.offer("end", "end");
            assertThat(reader.get(10, TimeUnit.SECONDS)).hasSize(keys).allSatisfy((k, v) -> assertThat(v).isEqualTo("" + (rounds - 1)));
        }
    }

    @Test @Timeout(5)
    void closingWakesTheWriterAndRefusesNewMessages() throws Exception {
        Outbox box = new Outbox();
        try (var pool = Executors.newSingleThreadExecutor()) {
            Future<String> writer = pool.submit(box::take);
            Thread.sleep(50);
            box.close();
            assertThat(writer.get()).isNull();
        }
        box.offer("a", "a");
        assertThat(box.size()).isZero();
    }

    private static final class Joined implements SubscriptionBook.Channel {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        final Set<String> now = Collections.synchronizedSet(new HashSet<>());
        @Override public void join(String u) { log.add("+" + u); now.add(u); }
        @Override public void leave(String u) { log.add("-" + u); now.remove(u); }
    }

    @Test
    void aChannelIsJoinedForTheFirstListenerAndLeftWithTheLast() {
        Joined channel = new Joined();
        SubscriptionBook<String> book = new SubscriptionBook<>(channel);
        book.add("mara", "x");
        book.add("mara", "y");
        book.add("mara", "y");
        book.remove("mara", "x");
        book.remove("mara", "stranger");
        assertThat(channel.log).containsExactly("+mara");
        book.remove("mara", "y");
        book.remove("mara", "y");
        assertThat(channel.log).containsExactly("+mara", "-mara");
    }

    @Test
    void theChannelsAlwaysMatchTheListenersUnderConcurrentChanges() throws Exception {
        Joined channel = new Joined();
        SubscriptionBook<Integer> book = new SubscriptionBook<>(channel);
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<?>> all = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                int me = t;
                all.add(pool.submit(() -> {
                    Random r = new Random(me);
                    for (int i = 0; i < 20_000; i++) { String u = "u" + r.nextInt(5); if (r.nextBoolean()) book.add(u, me); else book.remove(u, me); }
                }));
            }
            for (Future<?> f : all) f.get();
        }
        assertThat(channel.now).isEqualTo(book.users());
    }
}
