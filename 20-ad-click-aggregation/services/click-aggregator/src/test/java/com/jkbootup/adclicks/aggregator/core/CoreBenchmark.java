package com.jkbootup.adclicks.aggregator.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Measures the parts that decide the size of the system: how fast one thread judges and counts, what a remembered id costs, how wrong the
 * sketch is, and how many clicks are late for a given watermark delay. Run with {@code ./gradlew benchmark}.
 */
public final class CoreBenchmark {
    private CoreBenchmark() {}

    public static void main(String[] args) {
        speed();
        memory();
        sketch();
        lateness();
    }

    private static void speed() {
        List<Click> log = traffic(1_000_000, 100_000, 5_000);
        for (int round = 1; round <= 4; round++) {
            PartitionAggregator p = new PartitionAggregator(0, 1, 0, PartitionAggregator.NO_TIME, PartitionAggregator.NO_TIME, Rules.DEFAULT, 30_000,
                    new HotAds(CountMinSketch.forError(0.001, 0.01), 50));
            long start = System.nanoTime();
            int rows = 0, saves = 0;
            for (int i = 0; i < log.size(); i++) {
                p.accept(i, log.get(i));
                if (i % 5_000 == 4_999) {
                    rows += p.pendingRows();
                    saves++;
                    p.drain();
                }
            }
            double s = (System.nanoTime() - start) / 1e9;
            System.out.printf("core, round %d: %,.0f clicks/s on one thread (%.2f us each); %d rows per checkpoint of 5,000 clicks%n",
                    round, log.size() / s, s * 1e6 / log.size(), rows / saves);
        }
    }

    private static void memory() {
        int n = 2_000_000;
        long before = used();
        SeenClicks compact = new SeenClicks(14);
        for (int i = 0; i < n; i++) compact.add(Hash64.of("click-" + i), Clicks.T0 + i / 5);
        long flat = used() - before;
        before = used();
        Map<String, Long> plain = new HashMap<>();
        for (int i = 0; i < n; i++) plain.put("0f8fad5b-d9cb-469f-a165-" + (100_000_000_000L + i), Clicks.T0 + i / 5);
        long map = used() - before;
        System.out.printf("%,d ids: %.1f bytes each as fingerprints, %.1f bytes each in a HashMap of strings%n", n, flat / (double) n, map / (double) n);
        if (compact.size() + plain.size() == 0) throw new AssertionError();
    }

    private static void sketch() {
        Random random = new Random(5);
        Map<String, Integer> exact = new HashMap<>();
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < 1_000_000; i++) {
            String ad = "ad-" + (int) Math.pow(1_000_000, random.nextDouble());
            keys.add(ad);
            exact.merge(ad, 1, Integer::sum);
        }
        List<Map.Entry<String, Integer>> top = exact.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(50).toList();
        for (double epsilon : new double[] {0.01, 0.001, 0.0001}) {
            CountMinSketch s = CountMinSketch.forError(epsilon, 0.01);
            for (String k : keys) s.add(Hash64.of(k));
            long wrong = 0, worst = 0;
            for (var e : exact.entrySet()) {
                long d = s.estimate(Hash64.of(e.getKey())) - e.getValue();
                wrong += d;
                worst = Math.max(worst, d);
            }
            double topError = top.stream().mapToDouble(e -> (s.estimate(Hash64.of(e.getKey())) - e.getValue()) / (double) e.getValue()).max().orElse(0);
            System.out.printf("sketch with epsilon %.4f: %,d KB; %,d different ads in 1,000,000 clicks; mean error %.2f, worst %d, bound %.0f; worst of the top 50: %.3f %%%n",
                    epsilon, s.bytes() / 1024, exact.size(), wrong / (double) exact.size(), worst, s.errorBound(), topError * 100);
        }
    }

    /** 97 % of the clicks arrive within about a second, 2.5 % within some ten seconds (slow phones), 0.5 % were made offline and take minutes. */
    private static void lateness() {
        for (long delay : new long[] {5_000, 15_000, 30_000, 60_000, 120_000}) {
            Random random = new Random(9);
            PartitionAggregator p = new PartitionAggregator(0, 1, 0, PartitionAggregator.NO_TIME, PartitionAggregator.NO_TIME, Rules.DEFAULT, delay,
                    new HotAds(new CountMinSketch(64, 2), 5));
            int n = 1_000_000, late = 0;
            for (int i = 0; i < n; i++) {
                long received = Clicks.T0 + i * 2L;
                double kind = random.nextDouble();
                double mean = kind < 0.97 ? 300 : kind < 0.995 ? 10_000 : 240_000;
                long happened = received - (long) (-Math.log(1 - random.nextDouble()) * mean);
                Click c = new Click("c" + i, "acme.ad-" + i % 1_000, "d" + i, "i" + i, Clicks.PHONE, happened - 5_000, happened, received, 1);
                if (p.accept(i, c) == Verdict.LATE) late++;
            }
            System.out.printf("watermark delay %3d s: %.3f %% of the clicks are late; a minute is final %d s after it ends%n", delay / 1000, 100.0 * late / n, delay / 1000);
        }
    }

    private static List<Click> traffic(int n, int ads, int perSecond) {
        Random random = new Random(3);
        List<Click> log = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            long t = Clicks.T0 + i * 1000L / perSecond;
            String ad = "acme.ad-" + (int) Math.pow(ads, random.nextDouble());
            log.add(new Click("click-" + i, ad, "device-" + random.nextInt(1_000_000), "ip-" + random.nextInt(300_000), Clicks.PHONE, t - 4_000, t - random.nextInt(800), t, 250_000));
        }
        return log;
    }

    private static long used() {
        System.gc();
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }
}
