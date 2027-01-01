package com.jkbootup.metrics.query;

import com.jkbootup.metrics.model.Points;

/** Functions over the samples {@code [from, to)} of one series that lie in the window {@code (start, end]}. */
enum Ranges {
    RATE(2) {
        @Override
        double apply(Points p, int from, int to, long start, long end) {
            return grown(p, from, to, start, end, true) / ((end - start) / 1000.0);
        }
    },
    INCREASE(2) {
        @Override
        double apply(Points p, int from, int to, long start, long end) {
            return grown(p, from, to, start, end, true);
        }
    },
    DELTA(2) {
        @Override
        double apply(Points p, int from, int to, long start, long end) {
            return grown(p, from, to, start, end, false);
        }
    },
    /** The last two samples only: nervous, for looking closely at a short event, not for alerts. */
    IRATE(2) {
        @Override
        double apply(Points p, int from, int to, long start, long end) {
            double a = p.value(to - 2), b = p.value(to - 1);
            return (b < a ? b : b - a) / ((p.time(to - 1) - p.time(to - 2)) / 1000.0);
        }
    },
    SUM(1) {
        @Override
        double apply(Points p, int from, int to, long start, long end) {
            double sum = 0;
            for (int i = from; i < to; i++) sum += p.value(i);
            return sum;
        }
    },
    MIN(1) {
        @Override
        double apply(Points p, int from, int to, long start, long end) {
            double m = p.value(from);
            for (int i = from + 1; i < to; i++) if (p.value(i) < m || m != m) m = p.value(i);
            return m;
        }
    },
    MAX(1) {
        @Override
        double apply(Points p, int from, int to, long start, long end) {
            double m = p.value(from);
            for (int i = from + 1; i < to; i++) if (p.value(i) > m || m != m) m = p.value(i);
            return m;
        }
    },
    LAST(1) {
        @Override
        double apply(Points p, int from, int to, long start, long end) {
            return p.value(to - 1);
        }
    };

    final int minSamples;

    Ranges(int minSamples) {
        this.minSamples = minSamples;
    }

    abstract double apply(Points p, int from, int to, long start, long end);

    /**
     * How much the series grew in the window.
     *
     * <p>A counter only falls when its process restarted, and then it began again at zero: after 90, 100, 3 the growth is 10 + 3.
     *
     * <p>Samples do not lie on the edges of the window. Ten seconds of a minute may be before the first or after the last one, and
     * leaving them out would make every rate too small. So the growth is stretched to the edge, unless the edge is further away than a
     * scrape and a bit: then the series probably began or ended here, and it is stretched by half a scrape. A counter is never
     * stretched back to before the moment it would have been zero.
     */
    static double grown(Points p, int from, int to, long start, long end, boolean counter) {
        double grown = p.value(to - 1) - p.value(from);
        if (counter) for (int i = from + 1; i < to; i++) if (p.value(i) < p.value(i - 1)) grown += p.value(i - 1);
        double sampled = p.time(to - 1) - p.time(from), gap = sampled / (to - from - 1);
        double before = p.time(from) - start, after = end - p.time(to - 1);
        if (before >= gap * 1.1) before = gap / 2;
        if (after >= gap * 1.1) after = gap / 2;
        if (counter && grown > 0 && p.value(from) >= 0) before = Math.min(before, sampled * (p.value(from) / grown));
        return grown * ((sampled + before + after) / sampled);
    }
}
