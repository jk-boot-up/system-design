package com.jkbootup.judge.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The expected answers of the judge come from the model solutions, so those are compared with slow and obvious ones on small random inputs. */
class ProblemSeederTest {
    final Random random = new Random(404);

    @Test void samplesHaveTheAnswersFromTheStatements() {
        assertThat(ProblemSeeder.tideMarks("5\n3 1 4 1 5\n")).isEqualTo("3 5\n");
        assertThat(ProblemSeeder.calmVoyage("6 2\n5 7 6 3 4 5\n")).isEqualTo("3\n");
        assertThat(ProblemSeeder.seedMixture("3 2\n100 0.5000\n300 0.9000\n100 0.7000\n")).isEqualTo("0.850000000\n");
        assertThat(ProblemSeeder.lanternStreet("5 3\n1 3 4\n3 5 4\n1 5 9\n")).isEqualTo("8\n");
        assertThat(ProblemSeeder.lanternStreet("4 2\n1 2 1\n4 4 1\n")).isEqualTo("dark\n");
    }

    @Test void calmVoyageAgreesWithLookingAtEveryRun() {
        for (int round = 0; round < 500; round++) {
            int n = 1 + random.nextInt(12), k = random.nextInt(6);
            int[] v = random.ints(n, 0, 12).toArray();
            int best = 0;
            for (int a = 0; a < n; a++) for (int b = a, lo = 99, hi = -1; b < n; b++) {
                lo = Math.min(lo, v[b]);
                hi = Math.max(hi, v[b]);
                if (hi - lo <= k) best = Math.max(best, b - a + 1);
            }
            assertThat(ProblemSeeder.calmVoyage(n + " " + k + "\n" + text(v))).isEqualTo(best + "\n");
        }
    }

    @Test void lanternStreetAgreesWithTryingEveryChoice() {
        for (int round = 0; round < 500; round++) {
            int m = 1 + random.nextInt(7), n = 1 + random.nextInt(8);
            int[][] l = new int[n][];
            StringBuilder in = new StringBuilder(m + " " + n + "\n");
            for (int i = 0; i < n; i++) {
                int a = 1 + random.nextInt(m), b = a + random.nextInt(m - a + 1);
                l[i] = new int[] {a, b, 1 + random.nextInt(20)};
                in.append(a).append(' ').append(b).append(' ').append(l[i][2]).append('\n');
            }
            long best = Long.MAX_VALUE;
            for (int choice = 0; choice < 1 << n; choice++) {
                int lit = 0, cost = 0;
                for (int i = 0; i < n; i++) if ((choice >> i & 1) == 1) { cost += l[i][2]; for (int h = l[i][0]; h <= l[i][1]; h++) lit |= 1 << h; }
                if (Integer.bitCount(lit) == m) best = Math.min(best, cost);
            }
            assertThat(ProblemSeeder.lanternStreet(in.toString())).isEqualTo(best == Long.MAX_VALUE ? "dark\n" : best + "\n");
        }
    }

    @Test void seedMixtureAgreesWithAddingUpEveryChoice() {
        for (int round = 0; round < 300; round++) {
            int n = 1 + random.nextInt(8), k = 1 + random.nextInt(n);
            double[] w = new double[n], g = new double[n];
            StringBuilder in = new StringBuilder(n + " " + k + "\n");
            for (int i = 0; i < n; i++) { w[i] = 1 + random.nextInt(50); g[i] = random.nextInt(10_001) / 10_000.0; in.append((int) w[i]).append(' ').append(g[i]).append('\n'); }
            double best = 0;
            for (int a = 0; a + k <= n; a++) {
                double sum = 0, good = 0;
                for (int i = a; i < a + k; i++) { sum += w[i]; good += w[i] * g[i]; }
                best = Math.max(best, good / sum);
            }
            assertThat(Double.parseDouble(ProblemSeeder.seedMixture(in.toString()))).isCloseTo(best, org.assertj.core.data.Offset.offset(1e-8));
        }
        assertThat(String.format(Locale.ROOT, "%.1f", 0.5)).isEqualTo("0.5");
    }

    @Test void theTestDataIsTheSameOnEveryComputer() {
        var a = ProblemSeeder.drafts();
        var b = ProblemSeeder.drafts();
        for (int i = 0; i < a.size(); i++) assertThat(a.get(i).inputs()).isEqualTo(b.get(i).inputs());
        assertThat(a).allSatisfy(d -> assertThat(d.inputs().stream().mapToInt(String::length).max().orElse(0)).isLessThan(2_000_000));
    }

    private static String text(int[] v) { return java.util.Arrays.stream(v).mapToObj(Integer::toString).collect(java.util.stream.Collectors.joining(" ")) + "\n"; }
}
