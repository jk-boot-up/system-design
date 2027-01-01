package com.jkbootup.queue.client;

import com.jkbootup.queue.net.Api;
import com.jkbootup.queue.net.ErrorCode;
import com.jkbootup.queue.net.In;
import com.jkbootup.queue.net.Out;
import com.jkbootup.queue.net.QueueException;
import com.jkbootup.queue.record.BatchBuilder;
import com.jkbootup.queue.record.Compression;
import com.jkbootup.queue.record.TopicPartition;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.zip.CRC32C;

/**
 * Sends messages in batches. {@link #send} puts a message into the open batch of its partition and returns at once; one virtual thread per partition
 * sends the batches, one at a time. While a batch is on the way the next one fills up, so batches grow by themselves when the brokers are busy.
 *
 * <p>Every batch carries the id of the producer and sequence numbers. After a lost answer the same bytes are sent again and the leader recognises them,
 * so a retry neither doubles nor reorders messages. One batch on the way per partition is what keeps the order without any further rules.
 */
public final class Producer implements AutoCloseable {

    /**
     * @param acks              -1 every in-sync replica, 1 the leader, 0 do not wait for an answer at all
     * @param batchBytes        a batch is sent when it has reached this size …
     * @param lingerMs          … or when its first message has waited this long
     * @param deliveryTimeoutMs how long to keep trying before the message is reported as failed
     * @param bufferBytes       when this much is waiting, {@link #send} blocks: the producer must not outrun the brokers for long
     */
    public record Options(int acks, int batchBytes, long lingerMs, Compression compression, boolean idempotent, long deliveryTimeoutMs, int bufferBytes) {
        public static final Options DEFAULT = new Options(-1, 64 << 10, 2, Compression.NONE, true, 30_000, 32 << 20);

        public Options withAcks(int a) { return new Options(a, batchBytes, lingerMs, compression, idempotent, deliveryTimeoutMs, bufferBytes); }
        public Options withBatch(int bytes, long linger) { return new Options(acks, bytes, linger, compression, idempotent, deliveryTimeoutMs, bufferBytes); }
        public Options withCompression(Compression c) { return new Options(acks, batchBytes, lingerMs, c, idempotent, deliveryTimeoutMs, bufferBytes); }
        public Options withIdempotence(boolean on) { return new Options(acks, batchBytes, lingerMs, compression, on, deliveryTimeoutMs, bufferBytes); }
        public Options withDeliveryTimeout(long ms) { return new Options(acks, batchBytes, lingerMs, compression, idempotent, ms, bufferBytes); }
    }

    public record Sent(TopicPartition partition, long offset) {}

    private static final int REQUEST_TIMEOUT_MS = 5_000;

    private final ClusterClient cluster;
    private final boolean ownsCluster;
    private final Options options;
    private final Clock clock;
    private final Semaphore buffer;
    private final Map<TopicPartition, Lane> lanes = new ConcurrentHashMap<>();
    private final Map<String, Integer> sticky = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.LongAdder retries = new java.util.concurrent.atomic.LongAdder(), batches = new java.util.concurrent.atomic.LongAdder();
    private volatile boolean closing;

    public Producer(String brokers, String secret, Options options) { this(new ClusterClient(brokers, secret), true, options, Clock.systemUTC()); }

    public Producer(ClusterClient cluster, Options options) { this(cluster, false, options, Clock.systemUTC()); }

    private Producer(ClusterClient cluster, boolean ownsCluster, Options options, Clock clock) {
        this.cluster = cluster;
        this.ownsCluster = ownsCluster;
        this.options = options;
        this.clock = clock;
        this.buffer = new Semaphore(options.bufferBytes());
    }

    public long retries() { return retries.sum(); }
    public long batches() { return batches.sum(); }

    /** The same key always goes to the same partition, as long as the number of partitions does not change: that is what keeps messages of one key in order. */
    public static int partitionFor(byte[] key, int partitions) {
        var crc = new CRC32C();
        crc.update(key);
        long mixed = crc.getValue() * 0x9E3779B97F4A7C15L;
        return Math.floorMod((int) (mixed >>> 32), partitions);
    }

    public CompletableFuture<Sent> send(String topic, byte[] key, byte[] value) {
        int partitions = partitions(topic);
        int p = key != null ? partitionFor(key, partitions) : sticky.computeIfAbsent(topic, t -> ThreadLocalRandom.current().nextInt(partitions));
        return send(new TopicPartition(topic, p), key, value);
    }

    public CompletableFuture<Sent> send(TopicPartition to, byte[] key, byte[] value) {
        if (closing) throw new IllegalStateException("the producer is closed");
        int bytes = 32 + (key == null ? 0 : key.length) + (value == null ? 0 : value.length);
        if (bytes > options.bufferBytes()) return CompletableFuture.failedFuture(new QueueException(ErrorCode.BATCH_TOO_LARGE, bytes + " bytes"));
        buffer.acquireUninterruptibly(bytes);
        return lanes.computeIfAbsent(to, Lane::new).add(key, value, bytes);
    }

    private int partitions(String topic) {
        var t = cluster.view().topics().get(topic);
        if (t == null) t = cluster.retrying(10_000, () -> {
            var found = cluster.refresh().topics().get(topic);
            if (found == null) throw new QueueException(ErrorCode.UNKNOWN_PARTITION, "no topic " + topic);
            return found;
        });
        return t.partitions().size();
    }

    /** Waits until everything that was handed over before this call is confirmed or has failed. */
    public void flush() {
        for (Lane l : lanes.values()) l.flush();
    }

    @Override
    public void close() {
        flush();
        closing = true;
        lanes.values().forEach(Lane::wake);
        if (ownsCluster) cluster.close();
    }

    private static final class Pending {
        final BatchBuilder batch;
        final List<CompletableFuture<Sent>> answers = new ArrayList<>();
        final long openedAt = System.nanoTime();
        int bytes;

        Pending(int size) { batch = new BatchBuilder(Math.min(size, 16 << 10)); }
    }

    /** The queue of one partition and the thread that empties it. */
    private final class Lane {
        final TopicPartition to;
        final ReentrantLock lock = new ReentrantLock();
        final Condition changed = lock.newCondition();
        final ArrayDeque<Pending> queue = new ArrayDeque<>();
        boolean sending, flushing;
        long producerId = newProducerId();
        int sequence;

        Lane(TopicPartition to) {
            this.to = to;
            Thread.ofVirtual().name("send-" + to).start(this::run);
        }

        CompletableFuture<Sent> add(byte[] key, byte[] value, int bytes) {
            var answer = new CompletableFuture<Sent>();
            lock.lock();
            try {
                Pending open = queue.peekLast();
                if (open == null || open.batch.sizeInBytes() + bytes > options.batchBytes() && open.batch.count() > 0) {
                    if (open != null) sticky.computeIfPresent(to.topic(), (t, p) -> p == to.partition() ? ThreadLocalRandom.current().nextInt(partitions(t)) : p);
                    open = new Pending(options.batchBytes());
                    queue.add(open);
                }
                open.batch.add(clock.millis(), key, value);
                open.bytes += bytes;
                open.answers.add(answer);
                if (open.answers.size() == 1 || open.batch.sizeInBytes() >= options.batchBytes()) changed.signalAll();
            } finally {
                lock.unlock();
            }
            return answer;
        }

        void flush() {
            lock.lock();
            try {
                flushing = true;
                changed.signalAll();
                while (sending || !queue.isEmpty()) changed.awaitUninterruptibly();
                flushing = false;
            } finally {
                lock.unlock();
            }
        }

        void wake() {
            lock.lock();
            try {
                changed.signalAll();
            } finally {
                lock.unlock();
            }
        }

        private void run() {
            for (Pending next = take(); next != null; next = take()) {
                try {
                    deliver(next);
                } finally {
                    buffer.release(next.bytes);
                    lock.lock();
                    try {
                        sending = false;
                        changed.signalAll();
                    } finally {
                        lock.unlock();
                    }
                }
            }
        }

        private Pending take() {
            lock.lock();
            try {
                while (true) {
                    Pending first = queue.peekFirst();
                    if (first == null) {
                        if (closing) return null;
                        changed.await();
                        continue;
                    }
                    long left = first.openedAt + TimeUnit.MILLISECONDS.toNanos(options.lingerMs()) - System.nanoTime();
                    if (queue.size() > 1 || first.batch.sizeInBytes() >= options.batchBytes() || left <= 0 || flushing || closing) {
                        sending = true;
                        return queue.pollFirst();
                    }
                    changed.awaitNanos(left);
                }
            } catch (InterruptedException e) {
                return null;
            } finally {
                lock.unlock();
            }
        }

        private void deliver(Pending p) {
            batches.increment();
            ByteBuffer bytes = p.batch.build(options.compression(), options.idempotent() ? producerId : BatchBuilder.NO_PRODUCER, sequence);
            long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(options.deliveryTimeoutMs());
            for (int attempt = 0; ; attempt++) {
                QueueException failure;
                try {
                    var body = new Out(bytes.remaining() + 64).i8(options.acks()).i32(REQUEST_TIMEOUT_MS).str(to.topic()).i32(to.partition()).bytes(bytes);
                    var connection = cluster.connectionTo(cluster.leaderOf(to), "produce");
                    CompletableFuture<In> answer = connection.send(Api.PRODUCE, body);
                    long base = options.acks() == 0 ? -1 : connection.await(answer, REQUEST_TIMEOUT_MS + 2000).i64();
                    sequence = sequence + p.answers.size() & Integer.MAX_VALUE;
                    for (int i = 0; i < p.answers.size(); i++) p.answers.get(i).complete(new Sent(to, base < 0 ? -1 : base + i));
                    return;
                } catch (IOException e) {
                    failure = new QueueException(ErrorCode.REQUEST_TIMED_OUT, String.valueOf(e.getMessage()));
                } catch (QueueException e) {
                    failure = e;
                }
                if (!failure.code.retriable || options.acks() == 0 || System.nanoTime() > until) {
                    // The outcome of this batch may be unknown. A new id starts a new sequence, so the next batch does not look like a gap.
                    producerId = newProducerId();
                    sequence = 0;
                    for (var a : p.answers) a.completeExceptionally(failure);
                    return;
                }
                retries.increment();
                ClusterClient.backoff(attempt);
                try {
                    cluster.refresh();
                } catch (IOException e) {
                    // no broker reachable: the next attempt waits longer
                }
            }
        }
    }

    // 63 random bits: two of a million producers share an id with a probability of about one in twenty million.
    private static long newProducerId() { return ThreadLocalRandom.current().nextLong(Long.MAX_VALUE); }
}
