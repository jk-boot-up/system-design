package com.jkbootup.objects.core;

import java.util.Random;

/** Speed of the code on one core: ./gradlew benchmark. Two seconds of warm-up, then the best of five rounds. */
public final class CodecBenchmark {
    public static void main(String[] args) {
        System.out.printf("%-6s %18s %22s %22s%n", "code", "encode MB/s", "rebuild one MB/s", "rebuild two MB/s");
        for (int[] c : new int[][] {{1, 2}, {4, 2}, {6, 3}, {10, 4}}) {
            ReedSolomon rs = new ReedSolomon(c[0], c[1]);
            int len = (4 << 20) / rs.k;
            byte[] data = new byte[len * rs.k];
            new Random(1).nextBytes(data);
            byte[][] parity = rs.encode(data, len);
            double encode = best(() -> rs.encode(data, len), data.length);
            double one = best(() -> rebuild(rs, data, parity, len, 1), data.length), two = best(() -> rebuild(rs, data, parity, len, 2), data.length);
            System.out.printf("%-6s %18.0f %22.0f %22.0f%n", c[0] + "+" + c[1], encode, one, two);
        }
        for (int[] c : new int[][] {{1, 0}, {1, 1}, {1, 2}, {4, 2}, {6, 3}, {10, 4}}) {
            double p = DurabilityModel.annualLossProbability(c[0], c[1], 0.02, 6);
            System.out.printf("%d+%d overhead %.2f, mean years to loss %.3g, loss in a year %.3g, nines %.1f%n", c[0], c[1], DurabilityModel.overhead(c[0], c[1]), DurabilityModel.meanYearsToLoss(c[0], c[1], 0.02, 6), p, DurabilityModel.nines(p));
        }
    }

    private static void rebuild(ReedSolomon rs, byte[] data, byte[][] parity, int len, int lost) {
        byte[][] s = new byte[rs.total()][];
        for (int i = lost; i < rs.k; i++) s[i] = java.util.Arrays.copyOfRange(data, i * len, (i + 1) * len);
        for (int i = 0; i < Math.min(lost, rs.m); i++) s[rs.k + i] = parity[i];
        if (rs.k == 1) s[rs.k] = parity[0];
        rs.reconstruct(s, len);
    }

    private static double best(Runnable work, int bytes) {
        long until = System.nanoTime() + 2_000_000_000L;
        while (System.nanoTime() < until) work.run();
        double best = 0;
        for (int round = 0; round < 5; round++) {
            long t = System.nanoTime();
            for (int i = 0; i < 20; i++) work.run();
            best = Math.max(best, 20.0 * bytes / (System.nanoTime() - t) * 1000);
        }
        return best;
    }
}
