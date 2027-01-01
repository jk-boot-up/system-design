package com.jkbootup.queue.cli;

import com.jkbootup.queue.broker.Broker;
import com.jkbootup.queue.client.ClusterClient;
import com.jkbootup.queue.client.Consumer;
import com.jkbootup.queue.client.Producer;
import com.jkbootup.queue.record.TopicPartition;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Answers the question "was anything lost?" with a count instead of a promise. Numbered messages go in while somebody breaks the cluster;
 * afterwards the whole topic is read and compared with what was confirmed.
 */
public final class Trial {
    private Trial() {}

    /**
     * @param lost       confirmed to the producer but not in the topic
     * @param repeated   in the topic more than once
     * @param disordered came after a later message of the same key
     * @param longestGap the longest time without any confirmation, in milliseconds: what a failover looks like from outside
     */
    public record Result(long confirmed, long failed, long lost, long repeated, long disordered, long longestGap, long retries) {
        @Override
        public String toString() {
            return "confirmed=%d failed=%d lost=%d repeated=%d disordered=%d longest_gap_ms=%d retries=%d".formatted(confirmed, failed, lost, repeated, disordered, longestGap, retries);
        }
    }

    public static Result run(String brokers, String secret, String topic, long millis, int keys, int perSecond, Producer.Options options) throws InterruptedException {
        long run = System.nanoTime();                       // tells the messages of this run from older ones in the topic
        long startedAt = System.currentTimeMillis() - 60_000;                      // older ones are not even read; the clocks may differ a little
        Set<Long> confirmed = ConcurrentHashMap.newKeySet();
        var failed = new AtomicLong();
        var lastAt = new AtomicLong(System.nanoTime());
        var longest = new AtomicLong();
        long retries;
        try (var cluster = new ClusterClient(brokers, secret); var p = new Producer(cluster, options)) {
            long begin = System.nanoTime();
            for (long i = 0; System.nanoTime() - begin < millis * 1_000_000; i++) {
                long n = i, wait = begin + i * 1_000_000_000L / perSecond - System.nanoTime();
                if (wait > 1_000_000) Thread.sleep(wait / 1_000_000);
                byte[] value = ByteBuffer.allocate(16).putLong(run).putLong(n).array();
                p.send(topic, ("key-" + n % keys).getBytes(StandardCharsets.UTF_8), value).whenComplete((ok, error) -> {
                    if (error != null) {
                        failed.incrementAndGet();
                        return;
                    }
                    confirmed.add(n);
                    long now = System.nanoTime();
                    longest.accumulateAndGet(now - lastAt.getAndSet(now), Math::max);
                });
            }
            p.flush();
            retries = p.retries();
        }

        var counts = new long[2];                           // repeated, disordered
        Map<Long, Integer> seen = new HashMap<>();
        Map<String, Long> newest = new HashMap<>();
        read(brokers, secret, topic, startedAt, m -> {
            ByteBuffer v = ByteBuffer.wrap(m.message().value());
            if (v.remaining() != 16 || v.getLong() != run) return;
            long n = v.getLong();
            if (seen.merge(n, 1, Integer::sum) > 1) counts[0]++;
            else if (newest.merge(m.message().keyText(), n, Math::max) != n) counts[1]++;
        });
        long lost = confirmed.stream().filter(n -> !seen.containsKey(n)).count();
        return new Result(confirmed.size(), failed.get(), lost, counts[0], counts[1], longest.get() / 1_000_000, retries);
    }

    /** Everything that is committed at this moment, partition by partition in the order of the offsets. For small topics only: it is all in memory. */
    public static List<Consumer.Received> readAll(String brokers, String secret, String topic) {
        var out = new ArrayList<Consumer.Received>();
        read(brokers, secret, topic, Broker.EARLIEST, out::add);
        return out;
    }

    /** @param from a timestamp or {@link Broker#EARLIEST} */
    private static void read(String brokers, String secret, String topic, long from, java.util.function.Consumer<Consumer.Received> each) {
        try (var cluster = new ClusterClient(brokers, secret); var c = new Consumer(brokers, secret, new Consumer.Options(null, Consumer.Start.EARLIEST, 200, 1 << 20, 8 << 20, 5000, 60_000))) {
            Map<TopicPartition, Long> ends = new HashMap<>();
            for (int i = 0, n = refreshed(cluster, topic); i < n; i++) ends.put(new TopicPartition(topic, i), cluster.offset(new TopicPartition(topic, i), Broker.LATEST));
            c.assign(ends.keySet());
            if (from != Broker.EARLIEST) for (TopicPartition p : ends.keySet()) c.seek(p, cluster.offset(p, from));
            long until = System.nanoTime() + 60_000_000_000L;
            while (ends.entrySet().stream().anyMatch(e -> c.position(e.getKey()) < e.getValue())) {
                if (System.nanoTime() > until) throw new IllegalStateException("could not read " + topic + " to its end within a minute");
                c.poll(200).forEach(each);
            }
        }
    }

    private static int refreshed(ClusterClient cluster, String topic) {
        try {
            var t = cluster.refresh().topics().get(topic);
            if (t == null) throw new IllegalArgumentException("no topic " + topic);
            return t.partitions().size();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
