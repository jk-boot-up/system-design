package com.jkbootup.queue.cli;

import com.jkbootup.queue.admin.LatencyHistogram;
import com.jkbootup.queue.client.Consumer;
import com.jkbootup.queue.client.Producer;
import com.jkbootup.queue.record.Compression;
import java.nio.ByteBuffer;
import java.util.Random;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;

/**
 * The load generator. With a rate it sends on a fixed schedule and measures from the moment a message <em>should</em> have been sent: when the broker
 * stalls, the messages that had to wait count too. Without a rate it sends as fast as the producer accepts, which shows the throughput but makes the
 * latency a picture of the full buffer.
 */
final class Perf {
    private Perf() {}

    static void run(String brokers, String secret, Args a) throws InterruptedException {
        String topic = a.word(1, "topic");
        int size = Math.max(16, a.number("size", 200)), seconds = a.number("seconds", 10), warmup = a.number("warmup", 3);
        long rate = a.big("rate", 0);
        var options = Producer.Options.DEFAULT.withAcks(a.number("acks", -1)).withBatch(a.number("batch", 64 << 10), a.big("linger", 2))
                .withCompression(a.flag("compress") ? Compression.DEFLATE : Compression.NONE);
        var confirmed = new LatencyHistogram();
        var endToEnd = new LatencyHistogram();
        LongAdder sent = new LongAdder(), received = new LongAdder(), failed = new LongAdder();
        boolean consume = !a.flag("no-consumer");
        var state = new Object() { volatile long from = Long.MAX_VALUE; volatile boolean stop; };

        var consumer = Thread.ofPlatform().start(() -> {
            if (!consume) return;
            try (var c = new Consumer(brokers, secret, Consumer.Options.group("perf-" + System.nanoTime()).from(Consumer.Start.LATEST).withMaxPollRecords(5000))) {
                c.subscribe(topic);
                while (!state.stop) for (var m : c.poll(200)) {
                    long due = ByteBuffer.wrap(m.message().value()).getLong();
                    if (due < state.from) continue;
                    received.increment();
                    endToEnd.record(System.nanoTime() - due);
                }
            }
        });
        if (consume) Thread.sleep(3000);                    // let it join and find the end of the log first

        // Text that compresses about as well as JSON events do: random bytes would make compression look useless, zeros would make it look like magic.
        var random = new Random(7);
        byte[] filler = new byte[size];
        String words = "order customer amount currency status created shipped item quantity price ";
        for (int i = 0; i < size; i++) filler[i] = (byte) (random.nextInt(4) == 0 ? 'a' + random.nextInt(26) : words.charAt(i % words.length()));

        try (var p = new Producer(brokers, secret, options)) {
            long begin = System.nanoTime(), measureFrom = begin + warmup * 1_000_000_000L, end = measureFrom + seconds * 1_000_000_000L;
            state.from = measureFrom;
            for (long i = 0; ; i++) {
                long now = System.nanoTime();
                long due = rate > 0 ? begin + i * 1_000_000_000L / rate : now;
                while (rate > 0 && now < due) {
                    LockSupport.parkNanos(due - now);
                    now = System.nanoTime();
                }
                if (now >= end) break;
                boolean counts = due >= measureFrom;
                byte[] value = filler.clone();
                ByteBuffer.wrap(value).putLong(due);
                p.send(topic, null, value).whenComplete((ok, error) -> {
                    if (!counts) return;
                    if (error != null) failed.increment();
                    else {
                        sent.increment();
                        confirmed.record(System.nanoTime() - due);
                    }
                });
            }
            p.flush();
            double took = (System.nanoTime() - measureFrom) / 1e9;
            Thread.sleep(consume ? 500 : 0);
            state.stop = true;
            consumer.join();
            System.out.printf("acks=%d batch=%d linger=%dms size=%d %s%s: %,.0f messages/s, %.1f MB/s, %d failed, %d retries, %.0f messages per batch%n",
                    options.acks(), options.batchBytes(), options.lingerMs(), size, a.flag("compress") ? "compressed " : "", rate > 0 ? "at " + rate + "/s" : "at full speed",
                    sent.sum() / took, sent.sum() / took * size / 1e6, failed.sum(), p.retries(), (double) (sent.sum() + failed.sum()) * (warmup + seconds) / seconds / Math.max(1, p.batches()));
            print("confirmed ", confirmed);
            if (consume) {
                print("end to end", endToEnd);
                System.out.printf("  received   %,d of %,d%n", received.sum(), sent.sum());
            }
        }
    }

    private static void print(String what, LatencyHistogram h) {
        System.out.printf("  %s p50 %.2f ms, p95 %.2f ms, p99 %.2f ms, p99.9 %.2f ms%n", what, h.quantileNanos(.5) / 1e6, h.quantileNanos(.95) / 1e6, h.quantileNanos(.99) / 1e6, h.quantileNanos(.999) / 1e6);
    }
}
