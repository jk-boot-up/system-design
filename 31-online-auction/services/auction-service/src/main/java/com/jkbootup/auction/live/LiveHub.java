package com.jkbootup.auction.live;

import com.jkbootup.auction.core.AuctionView;
import java.io.IOException;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.LongFunction;

/**
 * Brings the newest state of an auction to everyone who watches it on this node.
 *
 * <p>A viewer has no queue. Each message is the complete state, so a slow viewer simply gets the newest one when they are ready,
 * and nothing builds up in memory. The bytes of a message are made once and shared by all viewers.
 */
public final class LiveHub implements AutoCloseable {
    /** Where the bytes go. An exception means that the viewer has left. */
    public interface Sink {
        void send(byte[] frame) throws IOException;

        void heartbeat() throws IOException;
    }

    public static final class FullException extends RuntimeException {
        FullException() { super("too many viewers on this node", null, false, false); }
    }

    private static final class Topic {
        final ReentrantLock lock = new ReentrantLock();
        final Condition news = lock.newCondition();
        AuctionView latest;
        byte[] frame;
        int viewers;                    // guarded by the map entry, not by the lock

        void offer(AuctionView view) {
            lock.lock();
            try {
                if (latest != null && view.seq() <= latest.seq()) return;       // late or repeated
                latest = view;
                frame = null;
                news.signalAll();
            } finally {
                lock.unlock();
            }
        }
    }

    private final ConcurrentHashMap<Long, Topic> topics = new ConcurrentHashMap<>();
    private final AtomicInteger viewers = new AtomicInteger();
    private final LiveBus bus;
    private final Duration frameGap, heartbeat;
    private final int maxViewers;
    private volatile boolean closing;

    public LiveHub(LiveBus bus, Duration frameGap, Duration heartbeat, int maxViewers) {
        this.bus = bus;
        this.frameGap = frameGap;
        this.heartbeat = heartbeat;
        this.maxViewers = maxViewers;
        bus.onMessage(this::offer);
    }

    /** A new state, from this node, from another node, or from the periodic re-read. Order and repetition do not matter. */
    public void offer(AuctionView view) {
        Topic t = topics.get(view.id());
        if (t != null) t.offer(view);
    }

    public void announce(AuctionView view) {
        offer(view);
        bus.publish(view);
    }

    /**
     * Serves one viewer on the calling thread until the auction ends, the viewer leaves or the node stops.
     *
     * @param snapshot reads the present state. It is called after subscribing: the other way round, a bid between the two would be
     *                 lost for this viewer.
     */
    public void watch(long auctionId, LongFunction<AuctionView> snapshot, Function<AuctionView, byte[]> encoder, Sink sink) throws IOException {
        Topic topic = join(auctionId);
        try {
            topic.offer(snapshot.apply(auctionId));
            long sent = -1;
            while (!closing) {
                byte[] frame = null;
                boolean over = false;
                topic.lock.lock();
                try {
                    long nanos = heartbeat.toNanos();
                    while (topic.latest.seq() <= sent && nanos > 0 && !closing) nanos = topic.news.awaitNanos(nanos);
                    if (topic.latest.seq() > sent) {
                        if (topic.frame == null) topic.frame = encoder.apply(topic.latest);
                        frame = topic.frame;
                        sent = topic.latest.seq();
                        over = topic.latest.over();
                    }
                } finally {
                    topic.lock.unlock();
                }
                if (closing) return;
                if (frame == null) { sink.heartbeat(); continue; }
                sink.send(frame);                               // outside the lock: a slow network must not hold up the others
                if (over) return;
                TimeUnit.NANOSECONDS.sleep(frameGap.toNanos());  // what happens now is merged into the next message
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            leave(auctionId);
        }
    }

    private Topic join(long id) {
        if (viewers.incrementAndGet() > maxViewers) {
            viewers.decrementAndGet();
            throw new FullException();
        }
        return topics.compute(id, (k, t) -> {
            if (t == null) { t = new Topic(); bus.subscribe(k); }
            t.viewers++;
            return t;
        });
    }

    private void leave(long id) {
        viewers.decrementAndGet();
        topics.computeIfPresent(id, (k, t) -> {
            if (--t.viewers > 0) return t;
            bus.unsubscribe(k);
            return null;
        });
    }

    public Set<Long> watched() { return Set.copyOf(topics.keySet()); }

    public int viewers() { return viewers.get(); }

    /** Lets every stream end, so that a stopping node does not wait for viewers. Browsers connect again by themselves, to another node. */
    public void drain() {
        closing = true;
        topics.values().forEach(t -> { t.lock.lock(); try { t.news.signalAll(); } finally { t.lock.unlock(); } });
    }

    @Override public void close() { drain(); }
}
