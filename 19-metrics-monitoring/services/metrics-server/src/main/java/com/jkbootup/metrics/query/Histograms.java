package com.jkbootup.metrics.query;

import com.jkbootup.metrics.model.Labels;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * Quantiles from histogram buckets. Each bucket counts the observations at or below its limit {@code le}. Buckets of many instances can
 * be added up before the quantile is taken, and that is the whole point: quantiles themselves cannot be averaged.
 */
final class Histograms {
    private Histograms() {
    }

    private record Bucket(double limit, Row row) {
    }

    static List<Row> quantile(double[] q, List<Row> rows, int steps) {
        TreeMap<Labels, List<Bucket>> groups = new TreeMap<>();
        for (Row r : rows) {
            String le = r.labels().get("le");
            if (le.isEmpty()) continue;                              // not a bucket
            double limit;
            try {
                limit = le.equals("+Inf") ? Double.POSITIVE_INFINITY : Double.parseDouble(le);
            } catch (NumberFormatException e) {
                continue;
            }
            groups.computeIfAbsent(r.labels().dropName().drop(Set.of("le")), k -> new ArrayList<>()).add(new Bucket(limit, r));
        }
        List<Row> out = new ArrayList<>();
        groups.forEach((labels, buckets) -> {
            buckets.sort(Comparator.comparingDouble(Bucket::limit));
            Row row = new Row(labels, steps);
            for (int i = 0; i < steps; i++) {
                List<double[]> at = new ArrayList<>();               // limit and count of the buckets that have a value at this step
                double floor = 0;
                for (Bucket b : buckets) {
                    if (!b.row.has().get(i)) continue;
                    // Rates of two buckets are rounded separately and can cross by a hair; counts must not fall as limits grow.
                    floor = Math.max(floor, b.row.values()[i]);
                    at.add(new double[]{b.limit, floor});
                }
                if (!at.isEmpty()) row.set(i, of(q[i], at));
            }
            if (!row.has().isEmpty()) out.add(row);
        });
        return out;
    }

    /** Finds the bucket that holds the wanted rank and assumes that observations are spread evenly inside it. */
    static double of(double q, List<double[]> buckets) {
        int n = buckets.size();
        if (n < 2 || buckets.getLast()[0] != Double.POSITIVE_INFINITY || Double.isNaN(q)) return Double.NaN;
        if (q < 0) return Double.NEGATIVE_INFINITY;
        if (q > 1) return Double.POSITIVE_INFINITY;
        double total = buckets.getLast()[1];
        if (!(total > 0)) return Double.NaN;
        double rank = q * total;
        int b = 0;
        while (b < n - 1 && buckets.get(b)[1] < rank) b++;
        if (b == n - 1) return buckets.get(n - 2)[0];                // beyond the last limit: "at least this much" is all we know
        double upper = buckets.get(b)[0];
        if (b == 0 && upper <= 0) return upper;
        double lower = b == 0 ? 0 : buckets.get(b - 1)[0], below = b == 0 ? 0 : buckets.get(b - 1)[1];
        double inside = buckets.get(b)[1] - below;
        return inside == 0 ? upper : lower + (upper - lower) * ((rank - below) / inside);
    }
}
