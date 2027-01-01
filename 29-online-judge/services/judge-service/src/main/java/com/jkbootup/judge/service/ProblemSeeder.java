package com.jkbootup.judge.service;

import com.jkbootup.judge.JudgeProperties;
import com.jkbootup.judge.store.JudgeStore;
import com.jkbootup.judge.store.Rows.ProblemRow;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.Function;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The problems of this judge, invented for it, with their tests. Inputs come from fixed seeds and the expected answers from the model solutions below, so the test data is
 * never stored in the repository and is the same everywhere.
 */
@Component
public class ProblemSeeder implements ApplicationRunner {
    private final JudgeStore store;
    private final TransactionTemplate tx;
    private final JudgeProperties properties;

    ProblemSeeder(JudgeStore store, TransactionTemplate tx, JudgeProperties properties) {
        this.store = store;
        this.tx = tx;
        this.properties = properties;
    }

    @Override public void run(ApplicationArguments args) {
        if (!properties.seedProblems()) return;
        for (Draft d : drafts()) {
            // "Do nothing" on the unique slug: with several nodes starting together, one of them adds the problem.
            tx.executeWithoutResult(t -> store.addProblem(d.row()).ifPresent(id -> {
                for (int i = 0; i < d.inputs().size(); i++) {
                    String in = d.inputs().get(i);
                    store.putTest(id, i + 1, i < d.samples(), store.putBlob(in.getBytes(StandardCharsets.UTF_8)), store.putBlob(d.solution().apply(in).getBytes(StandardCharsets.UTF_8)));
                }
            }));
        }
    }

    public record Draft(ProblemRow row, int samples, List<String> inputs, Function<String, String> solution) { }

    public static List<Draft> drafts() {
        Random r = new Random(290029);
        return List.of(
                new Draft(new ProblemRow(0, "tide-marks", "Tide marks", """
                        The keeper of a small harbour paints a line on the quay wall whenever the water stands higher than every line painted so far. The wall is empty at first, so the
                        first day always gets a line. Given the water level of each day, say how many lines there are in the end and on which day the last one was painted.

                        Input: the number of days n (1 to 100000), then n whole numbers between -1000000000 and 1000000000.
                        Output: the number of lines and the day of the last line, counted from 1.""", 400, 64, "TOKENS", 0), 2,
                        List.of("5\n3 1 4 1 5\n", "3\n7 7 7\n", "1\n-1000000000\n", tides(r, 50, 100), tides(r, 1000, 1_000_000), rising(1000), falling(1000), tides(r, 100_000, 1_000_000_000),
                                rising(100_000), falling(100_000)), ProblemSeeder::tideMarks),
                new Draft(new ProblemRow(0, "calm-voyage", "Calm voyage", """
                        A sailing school looks for the longest run of days on which beginners can go out. The wind may change from day to day, but over the whole run the strongest and the
                        weakest wind may differ by at most k. Find the length of the longest such run.

                        Input: n (1 to 100000) and k (0 to 1000000000), then n wind speeds between 0 and 1000000000.
                        Output: the length of the longest run. Looking at every start and every end is too slow for the large tests.""", 700, 64, "TOKENS", 0), 2,
                        List.of("6 2\n5 7 6 3 4 5\n", "4 0\n1 2 3 4\n", "1 0\n9\n", winds(r, 100, 10, 40), winds(r, 2000, 50, 90), winds(r, 5000, 1_000_000, 900_000), calm(r, 50_000),
                                winds(r, 100_000, 100, 101), calm(r, 100_000), calm(r, 100_000)), ProblemSeeder::calmVoyage),
                new Draft(new ProblemRow(0, "seed-mixture", "Seed mixture", """
                        Bags of seed stand in a row. Bag i weighs w grams, and a share g of its weight will sprout. A gardener takes exactly k bags that stand next to each other and mixes
                        them. What is the highest share of sprouting seed that the mixture can have?

                        Input: n and k (1 to n, n up to 50000), then n lines with w (1 to 10000, whole) and g (0 to 1, four digits).
                        Output: the highest share. A difference of 0.000001 is accepted.""", 600, 64, "NUMBERS", 1e-6), 2,
                        List.of("3 2\n100 0.5000\n300 0.9000\n100 0.7000\n", "2 1\n10 0.2500\n5 0.1000\n", "1 1\n1 0.0000\n", seeds(r, 50, 7), seeds(r, 1000, 1), seeds(r, 1000, 1000),
                                seeds(r, 20_000, 300), seeds(r, 50_000, 25_000)), ProblemSeeder::seedMixture),
                new Draft(new ProblemRow(0, "lantern-street", "Lantern street", """
                        A street has the houses 1 to m. Lantern i would light the houses a to b and costs c. Choose lanterns so that every house is lit, for the lowest total cost.

                        Input: m (1 to 5000) and n (1 to 5000), then n lines with a, b (1 to m, a not above b) and c (1 to 1000000).
                        Output: the lowest cost, or the word dark if some house cannot be lit.""", 900, 64, "TOKENS", 0), 2,
                        List.of("5 3\n1 3 4\n3 5 4\n1 5 9\n", "4 2\n1 2 1\n4 4 1\n", "1 1\n1 1 1000000\n", lanterns(r, 30, 60, 10), lanterns(r, 100, 40, 3), lanterns(r, 1000, 2000, 60),
                                lanterns(r, 5000, 5000, 2000), lanterns(r, 5000, 5000, 40), lanterns(r, 5000, 5000, 200)), ProblemSeeder::lanternStreet));
    }

    // ---------- model solutions ----------
    static String tideMarks(String in) {
        long[] v = numbers(in);
        long top = Long.MIN_VALUE;
        int lines = 0, last = 0;
        for (int day = 1; day <= v[0]; day++) if (v[day] > top) { top = v[day]; lines++; last = day; }
        return lines + " " + last + "\n";
    }

    /** Two queues keep the candidates for the strongest and the weakest wind of the window; every day enters and leaves each of them once. */
    static String calmVoyage(String in) {
        long[] v = numbers(in);
        int n = (int) v[0], from = 0, best = 0;
        Deque<Integer> high = new ArrayDeque<>(), low = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            long wind = v[i + 2];
            while (!high.isEmpty() && v[high.peekLast() + 2] <= wind) high.pollLast();
            while (!low.isEmpty() && v[low.peekLast() + 2] >= wind) low.pollLast();
            high.add(i);
            low.add(i);
            while (v[high.peekFirst() + 2] - v[low.peekFirst() + 2] > v[1]) {
                from++;
                if (high.peekFirst() < from) high.pollFirst();
                if (low.peekFirst() < from) low.pollFirst();
            }
            best = Math.max(best, i - from + 1);
        }
        return best + "\n";
    }

    static String seedMixture(String in) {
        String[] t = in.trim().split("\\s+");
        int n = Integer.parseInt(t[0]), k = Integer.parseInt(t[1]);
        long weight = 0, sprouting = 0;                         // in ten-thousandths, so that adding and removing bags stays exact
        double best = 0;
        for (int i = 0; i < n; i++) {
            weight += w(t, i);
            sprouting += w(t, i) * g(t, i);
            if (i >= k) {
                weight -= w(t, i - k);
                sprouting -= w(t, i - k) * g(t, i - k);
            }
            if (i >= k - 1) best = Math.max(best, sprouting / 10_000.0 / weight);
        }
        return String.format(Locale.ROOT, "%.9f\n", best);
    }

    private static long w(String[] t, int i) { return Long.parseLong(t[2 + 2 * i]); }
    private static long g(String[] t, int i) { return Math.round(Double.parseDouble(t[3 + 2 * i]) * 10_000); }

    /** cost[h] is the lowest cost to light houses 1 to h; lanterns are taken by their right end, and the best start lies anywhere in [a - 1, b - 1]. */
    static String lanternStreet(String in) {
        long[] v = numbers(in);
        int m = (int) v[0], n = (int) v[1];
        Integer[] order = new Integer[n];
        Arrays.setAll(order, i -> i);
        Arrays.sort(order, (x, y) -> Long.compare(v[2 + 3 * x + 1], v[2 + 3 * y + 1]));
        long none = Long.MAX_VALUE / 2;
        long[] cost = new long[m + 1];
        Arrays.fill(cost, none);
        cost[0] = 0;
        for (int i : order) {
            int a = (int) v[2 + 3 * i], b = (int) v[3 + 3 * i];
            long before = none;
            for (int h = a - 1; h <= b; h++) before = Math.min(before, cost[h]);
            cost[b] = Math.min(cost[b], before + v[4 + 3 * i]);
        }
        return cost[m] >= none ? "dark\n" : cost[m] + "\n";
    }

    // ---------- inputs ----------
    private static long[] numbers(String in) { return Arrays.stream(in.trim().split("\\s+")).mapToLong(Long::parseLong).toArray(); }
    private static String list(String head, java.util.stream.LongStream values) {
        return head + "\n" + values.mapToObj(Long::toString).collect(java.util.stream.Collectors.joining(" ")) + "\n";
    }
    private static String tides(Random r, int n, int range) { return list("" + n, r.longs(n, -range, range + 1L)); }
    private static String rising(int n) { return list("" + n, java.util.stream.LongStream.range(0, n).map(i -> i * 7 - 1000)); }
    private static String falling(int n) { return list("" + n, java.util.stream.LongStream.range(0, n).map(i -> 1_000_000_000 - i * 3)); }
    private static String winds(Random r, int n, int k, int range) { return list(n + " " + k, r.longs(n, 0, range)); }
    /** Nearly everything is one long run: the case that hurts a program which looks at every start and every end. */
    private static String calm(Random r, int n) {
        int storm = n / 10 + r.nextInt(n / 10);
        long[] v = r.longs(n, 500, 601).toArray();
        v[storm] = 1_000_000_000;
        return list(n + " 100", Arrays.stream(v));
    }
    private static String seeds(Random r, int n, int k) {
        StringBuilder s = new StringBuilder(n + " " + k + "\n");
        for (int i = 0; i < n; i++) s.append(1 + r.nextInt(10_000)).append(String.format(Locale.ROOT, " %.4f\n", r.nextInt(10_001) / 10_000.0));
        return s.toString();
    }
    private static String lanterns(Random r, int m, int n, int reach) {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int a = 1 + r.nextInt(m), b = Math.min(m, a + r.nextInt(reach));
            lines.add(a + " " + b + " " + (1 + r.nextInt(1_000_000)));
        }
        return m + " " + n + "\n" + String.join("\n", lines) + "\n";
    }
}
