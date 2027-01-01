package com.jkbootup.exchange.ops;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;

class LatencyHistogramTest {
    @Test
    void quantilesAreAtMostAboutThreePercentTooHigh() {
        SplittableRandom r = new SplittableRandom(1);
        LatencyHistogram h = new LatencyHistogram();
        long[] all = new long[100_000];
        for (int i = 0; i < all.length; i++) h.record(all[i] = (long) Math.exp(r.nextDouble(2, 22)));
        Arrays.sort(all);
        for (double q : new double[]{.5, .95, .99, .999}) {
            long exact = all[(int) Math.ceil(q * all.length) - 1];
            assertThat(h.quantile(q)).isBetween(exact, (long) (exact * 1.04) + 1);
        }
        assertThat(h.max()).isEqualTo(all[all.length - 1]);
        assertThat(h.count()).isEqualTo(all.length);
    }

    @Test
    void everyValueLiesInsideItsBucket() {
        for (long v = 0; v < 100_000; v++) {
            int b = LatencyHistogram.bucket(v);
            assertThat(LatencyHistogram.upper(b)).isGreaterThanOrEqualTo(v);
            if (b > 0) assertThat(LatencyHistogram.upper(b - 1)).isLessThan(v);
        }
    }
}
