package com.jkbootup.auction.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.auction.core.Auction.Status;
import com.jkbootup.auction.core.AuctionView;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class LiveHubTest {
    static final class FakeBus implements LiveBus {
        final Set<Long> subscribed = ConcurrentHashMap.newKeySet();
        final List<AuctionView> published = Collections.synchronizedList(new ArrayList<>());
        Consumer<AuctionView> receiver;
        public void onMessage(Consumer<AuctionView> r) { receiver = r; }
        public void publish(AuctionView v) { published.add(v); }
        public void subscribe(long id) { subscribed.add(id); }
        public void unsubscribe(long id) { subscribed.remove(id); }
        public void close() { }
    }

    static final class Viewer implements LiveHub.Sink {
        final List<Long> got = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger beats = new AtomicInteger();
        volatile CountDownLatch gate = new CountDownLatch(0);
        volatile boolean gone;
        public void send(byte[] frame) throws IOException {
            if (gone) throw new IOException("viewer left");
            try { gate.await(); } catch (InterruptedException e) { throw new IOException(e); }
            got.add(Long.parseLong(new String(frame)));
        }
        public void heartbeat() throws IOException { if (gone) throw new IOException("viewer left"); beats.incrementAndGet(); }
    }

    final FakeBus bus = new FakeBus();
    final AtomicInteger encoded = new AtomicInteger();

    static AuctionView view(long seq, Status status) {
        return new AuctionView(5, seq, status, 100 + seq, 101 + seq, "asha", (int) seq, Instant.EPOCH, 0, true);
    }

    Thread watch(LiveHub hub, Viewer viewer, long snapshotSeq) {
        return Thread.ofVirtual().start(() -> {
            try {
                hub.watch(5, id -> view(snapshotSeq, Status.OPEN), v -> { encoded.incrementAndGet(); return Long.toString(v.seq()).getBytes(); }, viewer);
            } catch (IOException left) { /* what a closed browser looks like */ }
        });
    }

    static void until(BooleanSupplier c) throws InterruptedException {
        for (int i = 0; i < 500 && !c.getAsBoolean(); i++) Thread.sleep(10);
        assertThat(c.getAsBoolean()).isTrue();
    }

    @Test void aViewerGetsTheSnapshotThenOnlyNewerStatesAndTheStreamEndsWithTheAuction() throws Exception {
        var hub = new LiveHub(bus, Duration.ofMillis(1), Duration.ofSeconds(5), 10);
        var v = new Viewer();
        Thread t = watch(hub, v, 3);
        until(() -> v.got.size() == 1);
        bus.receiver.accept(view(2, Status.OPEN));          // late
        bus.receiver.accept(view(3, Status.OPEN));          // repeated
        bus.receiver.accept(view(6, Status.OPEN));          // 4 and 5 were lost: 6 is complete, so nothing is missing
        until(() -> v.got.size() == 2);
        hub.announce(view(7, Status.SOLD));
        t.join(5000);
        assertThat(v.got).containsExactly(3L, 6L, 7L);
        assertThat(bus.published).extracting(AuctionView::seq).containsExactly(7L);
        assertThat(hub.viewers()).isZero();
    }

    @Test void aSlowViewerSkipsToTheNewestAndDoesNotHoldUpTheOther() throws Exception {
        var hub = new LiveHub(bus, Duration.ZERO, Duration.ofSeconds(5), 10);
        var slow = new Viewer();
        var fast = new Viewer();
        slow.gate = new CountDownLatch(1);
        watch(hub, slow, 0);
        watch(hub, fast, 0);
        until(() -> fast.got.size() == 1);
        for (long s = 1; s <= 50; s++) {
            long seq = s;
            hub.offer(view(s, Status.OPEN));
            until(() -> fast.got.contains(seq));
        }
        slow.gate.countDown();
        until(() -> slow.got.contains(50L));
        assertThat(fast.got).hasSize(51);
        assertThat(slow.got).containsExactly(0L, 50L);
        hub.close();
    }

    @Test void manyStatesWithinTheGapBecomeOneMessage() throws Exception {
        var hub = new LiveHub(bus, Duration.ofMillis(300), Duration.ofSeconds(5), 10);
        var v = new Viewer();
        watch(hub, v, 0);
        until(() -> v.got.size() == 1);
        for (long s = 1; s <= 100; s++) hub.offer(view(s, Status.OPEN));
        until(() -> v.got.contains(100L));
        assertThat(v.got).containsExactly(0L, 100L);
        hub.close();
    }

    @Test void theBytesAreMadeOnceForAllViewers() throws Exception {
        var hub = new LiveHub(bus, Duration.ZERO, Duration.ofSeconds(5), 100);
        var viewers = new ArrayList<Viewer>();
        for (int i = 0; i < 50; i++) { viewers.add(new Viewer()); watch(hub, viewers.getLast(), 1); }
        until(() -> viewers.stream().allMatch(v -> v.got.size() == 1));
        assertThat(encoded).hasValue(1);
        hub.close();
    }

    @Test void theBusIsHeardOnlyWhileSomebodyWatches() throws Exception {
        var hub = new LiveHub(bus, Duration.ZERO, Duration.ofMillis(20), 10);
        var v = new Viewer();
        Thread t = watch(hub, v, 0);
        until(() -> v.beats.get() > 1);
        assertThat(bus.subscribed).containsExactly(5L);
        v.gone = true;
        t.join(5000);
        assertThat(bus.subscribed).isEmpty();
        assertThat(hub.watched()).isEmpty();
    }

    @Test void oneViewerTooManyIsTurnedAway() throws Exception {
        var hub = new LiveHub(bus, Duration.ZERO, Duration.ofSeconds(5), 1);
        var v = new Viewer();
        watch(hub, v, 0);
        until(() -> v.got.size() == 1);
        assertThatThrownBy(() -> hub.watch(5, id -> view(0, Status.OPEN), x -> new byte[0], new Viewer())).isInstanceOf(LiveHub.FullException.class);
        assertThat(hub.viewers()).isEqualTo(1);
        hub.close();
    }

    @Test void stoppingTheNodeEndsEveryStreamAtOnce() throws Exception {
        var hub = new LiveHub(bus, Duration.ZERO, Duration.ofMinutes(5), 10);
        var v = new Viewer();
        Thread t = watch(hub, v, 0);
        until(() -> v.got.size() == 1);
        hub.drain();
        t.join(2000);
        assertThat(t.isAlive()).isFalse();
    }
}
