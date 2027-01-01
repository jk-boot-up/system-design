package com.jkbootup.metrics.query;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Points;
import com.jkbootup.metrics.model.Stale;
import com.jkbootup.metrics.storage.Tsdb;
import com.jkbootup.metrics.storage.Want;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.DoubleBinaryOperator;
import java.util.function.DoubleUnaryOperator;

/**
 * Evaluates a query for a row of points in time.
 *
 * <p>It works operator by operator, not step by step: a selector loads its samples once for the whole graph, then each function
 * walks along the steps. A graph of 250 steps over {@code rate(x[5m])} at one step a minute would otherwise decode every chunk
 * about five times.
 */
public final class Engine {
    public static final long LOOKBACK_MS = 5 * 60_000;
    public static final int MAX_STEPS = 11_000;

    private final Tsdb db;
    private final long maxSamples, timeoutNanos;

    public Engine(Tsdb db, long maxSamples, long timeoutMs) {
        this.db = db;
        this.maxSamples = maxSamples;
        this.timeoutNanos = timeoutMs * 1_000_000;
    }

    public record Result(long[] times, Value value) {
    }

    /** One point in time: what alert rules and single numbers use. */
    public Result instant(String query, long time) {
        return instant(Parser.parse(query), time);
    }

    public Result instant(Expr query, long time) {
        return run(query, new long[]{time}, 0);
    }

    public Result range(String query, long from, long to, long step) {
        if (step <= 0) throw new QueryException("the step must be longer than zero");
        if (to < from) throw new QueryException("the end lies before the start");
        long steps = (to - from) / step + 1;
        if (steps > MAX_STEPS) throw new QueryException(steps + " steps are more than the limit of " + MAX_STEPS + "; use a larger step");
        long[] times = new long[(int) steps];
        for (int i = 0; i < times.length; i++) times[i] = from + i * step;
        return run(Parser.parse(query), times, step);
    }

    private Result run(Expr e, long[] times, long step) {
        return new Result(times, new Evaluation(times, step).eval(e));
    }

    /** The state of one running query. */
    private final class Evaluation {
        final long[] times;
        final long step, deadline = System.nanoTime() + timeoutNanos;
        long budget = maxSamples;

        Evaluation(long[] times, long step) {
            this.times = times;
            this.step = step;
        }

        void checkTime() {
            if (System.nanoTime() - deadline > 0) throw new QueryException("the query took longer than " + timeoutNanos / 1_000_000 + " ms");
        }

        Value eval(Expr e) {
            checkTime();
            return switch (e) {
                case Expr.Num n -> new Value.Scalar(filled(n.value()));
                case Expr.Negate n -> map(eval(n.arg()), v -> -v);
                case Expr.Selector s -> instantSelector(s);
                case Expr.Call c -> call(c);
                case Expr.Aggregate a -> new Value.Vector(Aggregations.apply(a, vector(eval(a.arg()), a.op()).rows(),
                        a.param() == null ? null : scalar(eval(a.param()), a.op()), times.length));
                case Expr.Binary b -> Binaries.apply(b, eval(b.left()), eval(b.right()), times.length);
            };
        }

        private double[] filled(double v) {
            double[] out = new double[times.length];
            Arrays.fill(out, v);
            return out;
        }

        private TreeMap<Labels, Points> load(Expr.Selector s, long back, Want want, long resolution) {
            // Left-open: with a sample exactly every 15 s, a window of one minute holds four samples, wherever it starts.
            TreeMap<Labels, Points> data = db.select(s.matchers(), times[0] - s.offsetMs() - back + 1, times[times.length - 1] - s.offsetMs(),
                    want, resolution, budget);
            for (Points p : data.values()) budget -= p.size();
            return data;
        }

        /** The coarsest stored window that still gives every step its own data. */
        private long resolutionFor(long limit) {
            long best = 0;
            for (long r : db.resolutions()) if (r <= limit) best = r;
            return best;
        }

        /** The newest sample at or before each step, if it is not too old and the series had not ended. */
        private Value instantSelector(Expr.Selector s) {
            if (s.rangeMs() > 0) throw new QueryException("a range such as [5m] must be inside a function such as rate()");
            long resolution = resolutionFor(step), back = Math.max(LOOKBACK_MS, 2 * resolution);
            List<Row> rows = new ArrayList<>();
            load(s, back, Want.VALUES, resolution).forEach((labels, p) -> {
                Row row = new Row(labels, times.length);
                for (int i = 0; i < times.length; i++) {
                    long t = times[i] - s.offsetMs();
                    int at = p.countUpTo(t) - 1;
                    if (at >= 0 && p.time(at) > t - back && !Stale.is(p.value(at))) row.set(i, p.value(at));
                }
                if (!row.has().isEmpty()) rows.add(row);
            });
            return new Value.Vector(rows);
        }

        private Value call(Expr.Call c) {
            switch (c.function()) {
                case "time" -> {
                    double[] v = new double[times.length];
                    for (int i = 0; i < v.length; i++) v[i] = times[i] / 1000.0;
                    return new Value.Scalar(v);
                }
                case "abs" -> {
                    return map(eval(c.args().getFirst()), Math::abs);
                }
                case "absent" -> {
                    return absent(c.args().getFirst());
                }
                case "histogram_quantile" -> {
                    double[] q = scalar(eval(c.args().getFirst()), c.function());
                    return new Value.Vector(Histograms.quantile(q, vector(eval(c.args().get(1)), c.function()).rows(), times.length));
                }
                default -> {
                    if (!(c.args().getFirst() instanceof Expr.Selector s) || s.rangeMs() == 0)
                        throw new QueryException(c.function() + " needs a range, for example " + c.function() + "(metric[5m])");
                    return overRange(c.function(), s);
                }
            }
        }

        /** 1 when the expression has no result at all: the only way to be alerted about something that is not there. */
        private Value absent(Expr arg) {
            BitSet any = new BitSet();
            for (Row r : vector(eval(arg), "absent").rows()) any.or(r.has());
            Map<String, String> known = new HashMap<>();
            if (arg instanceof Expr.Selector s)
                for (var m : s.matchers()) if (m.op() == com.jkbootup.metrics.model.Matcher.Op.EQ && !m.name().equals(Labels.NAME)) known.put(m.name(), m.value());
            Row row = new Row(Labels.of(known), times.length);
            for (int i = 0; i < times.length; i++) if (!any.get(i)) row.set(i, 1);
            return new Value.Vector(row.has().isEmpty() ? List.of() : List.of(row));
        }

        private Value overRange(String function, Expr.Selector s) {
            // At least two windows must fit into the range, or a coarse block could leave a step without data.
            long resolution = resolutionFor(Math.min(step, s.rangeMs() / 2));
            if (function.equals("avg_over_time")) {                  // an average of averages is wrong; sum and count can be combined
                Value sum = over(s, Want.SUM, resolution, Ranges.SUM), count = over(s, Want.COUNT, resolution, Ranges.SUM);
                return Binaries.apply(new Expr.Binary("/", null, null, false, null, false), sum, count, times.length);
            }
            return switch (function) {
                case "rate" -> over(s, Want.COUNTER, resolution, Ranges.RATE);
                case "increase" -> over(s, Want.COUNTER, resolution, Ranges.INCREASE);
                case "irate" -> over(s, Want.COUNTER, resolution, Ranges.IRATE);
                case "delta" -> over(s, Want.VALUES, resolution, Ranges.DELTA);
                case "sum_over_time" -> over(s, Want.SUM, resolution, Ranges.SUM);
                case "count_over_time" -> over(s, Want.COUNT, resolution, Ranges.SUM);
                case "min_over_time" -> over(s, Want.MIN, resolution, Ranges.MIN);
                case "max_over_time" -> over(s, Want.MAX, resolution, Ranges.MAX);
                case "last_over_time" -> over(s, Want.VALUES, resolution, Ranges.LAST);
                default -> throw new QueryException("unknown function " + function);
            };
        }

        private Value over(Expr.Selector s, Want want, long resolution, Ranges f) {
            List<Row> rows = new ArrayList<>();
            load(s, s.rangeMs(), want, resolution).forEach((labels, all) -> {
                checkTime();
                Points p = withoutStale(all);
                Row row = new Row(f == Ranges.LAST ? labels : labels.dropName(), times.length);
                for (int i = 0; i < times.length; i++) {
                    long end = times[i] - s.offsetMs(), start = end - s.rangeMs();
                    int from = p.countUpTo(start), to = p.countUpTo(end);
                    if (to - from >= f.minSamples) row.set(i, f.apply(p, from, to, start, end));
                }
                if (!row.has().isEmpty()) rows.add(row);
            });
            return new Value.Vector(distinct(rows));
        }

        private static Points withoutStale(Points p) {
            Points out = new Points(p.size());
            for (int i = 0; i < p.size(); i++) if (!Stale.is(p.value(i))) out.add(p.time(i), p.value(i));
            return out;
        }

        private static Value map(Value v, DoubleUnaryOperator f) {
            return switch (v) {
                case Value.Scalar s -> new Value.Scalar(Arrays.stream(s.values()).map(f).toArray());
                case Value.Vector x -> new Value.Vector(distinct(x.rows().stream()
                        .map(r -> new Row(r.labels().dropName(), Arrays.stream(r.values()).map(f).toArray(), r.has())).toList()));
            };
        }
    }

    static Value.Vector vector(Value v, String who) {
        if (v instanceof Value.Vector x) return x;
        throw new QueryException(who + " needs series, not a number");
    }

    static double[] scalar(Value v, String who) {
        if (v instanceof Value.Scalar s) return s.values();
        throw new QueryException(who + " needs a number, not series");
    }

    /**
     * Dropping the metric name can make two series equal, as in {@code rate({job="shop"}[5m])}. Where they do not overlap in time
     * they are one series; where they do the answer would be a guess, so it is an error.
     */
    static List<Row> distinct(List<Row> rows) {
        Map<Labels, Row> out = new LinkedHashMap<>();
        for (Row r : rows) {
            Row o = out.putIfAbsent(r.labels(), r);
            if (o == null) continue;
            if (o.has().intersects(r.has())) throw new QueryException("two series have the same labels after the metric name is dropped: " + r.labels());
            Row both = new Row(o.labels(), o.values().clone(), (BitSet) o.has().clone());
            r.has().stream().forEach(i -> both.set(i, r.values()[i]));
            out.put(r.labels(), both);
        }
        return new ArrayList<>(out.values());
    }

    /** Aggregation over series. */
    private static final class Aggregations {
        static List<Row> apply(Expr.Aggregate a, List<Row> rows, double[] param, int steps) {
            TreeMap<Labels, List<Row>> groups = new TreeMap<>();
            for (Row r : rows) {
                Labels key = a.without() ? r.labels().dropName().drop(a.labels()) : r.labels().keep(a.labels());
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
            }
            List<Row> out = new ArrayList<>();
            groups.forEach((labels, members) -> {
                if (a.op().endsWith("k")) out.addAll(topOrBottom(a.op().equals("topk"), members, param, steps));
                else out.add(combine(a.op(), labels, members, param, steps));
            });
            return out;
        }

        private static Row combine(String op, Labels labels, List<Row> members, double[] param, int steps) {
            Row out = new Row(labels, steps);
            for (int i = 0; i < steps; i++) {
                double[] v = new double[members.size()];
                int n = 0;
                for (Row r : members) if (r.has().get(i)) v[n++] = r.values()[i];
                if (n == 0) continue;
                double x = v[0];
                for (int k = 1; k < n; k++) x = switch (op) {
                    case "min" -> x < v[k] || v[k] != v[k] ? x : v[k];
                    case "max" -> x > v[k] || v[k] != v[k] ? x : v[k];
                    default -> x + v[k];
                };
                out.set(i, switch (op) {
                    case "count" -> n;
                    case "avg" -> x / n;
                    case "quantile" -> quantile(param[i], Arrays.copyOf(v, n));
                    default -> x;
                });
            }
            return out;
        }

        private static double quantile(double q, double[] v) {
            if (q < 0) return Double.NEGATIVE_INFINITY;
            if (q > 1) return Double.POSITIVE_INFINITY;
            Arrays.sort(v);
            double rank = q * (v.length - 1);
            int lo = (int) Math.floor(rank), hi = Math.min(v.length - 1, lo + 1);
            return v[lo] + (v[hi] - v[lo]) * (rank - lo);
        }

        /** Keeps whole series with their labels; the members of the top may change from step to step. */
        private static List<Row> topOrBottom(boolean top, List<Row> members, double[] k, int steps) {
            Map<Row, Row> out = new LinkedHashMap<>();
            for (int i = 0; i < steps; i++) {
                int at = i;
                Comparator<Row> byValue = Comparator.comparingDouble(r -> r.values()[at]);
                members.stream().filter(r -> r.has().get(at)).sorted(top ? byValue.reversed() : byValue).limit((long) Math.max(0, k[i]))
                        .forEach(r -> out.computeIfAbsent(r, x -> new Row(x.labels(), steps)).set(at, r.values()[at]));
            }
            return new ArrayList<>(out.values());
        }
    }

    /** Operators between two results. */
    private static final class Binaries {
        private static final Set<String> COMPARE = Set.of("==", "!=", ">", "<", ">=", "<=");

        static Value apply(Expr.Binary b, Value l, Value r, int steps) {
            boolean compare = COMPARE.contains(b.op()), filter = compare && !b.bool();
            if (Set.of("and", "or", "unless").contains(b.op())) return new Value.Vector(sets(b, vector(l, b.op()).rows(), vector(r, b.op()).rows(), steps));
            DoubleBinaryOperator f = operator(b.op());
            if (l instanceof Value.Scalar x && r instanceof Value.Scalar y) {
                if (filter) throw new QueryException("a comparison of two numbers needs 'bool'");
                double[] out = new double[steps];
                for (int i = 0; i < steps; i++) out[i] = f.applyAsDouble(x.values()[i], y.values()[i]);
                return new Value.Scalar(out);
            }
            List<Row> rows = new ArrayList<>();
            if (l instanceof Value.Vector x && r instanceof Value.Vector y) {
                Map<Labels, Row> right = new HashMap<>();
                for (Row row : y.rows()) unique(right, key(b, row), row, "right");
                Map<Labels, Row> left = new HashMap<>();
                for (Row a : x.rows()) {
                    Labels key = key(b, a);
                    unique(left, key, a, "left");
                    Row c = right.get(key);
                    if (c == null) continue;
                    Labels labels = b.on() != null ? key : filter ? a.labels() : a.labels().dropName();
                    Row out = new Row(labels, steps);
                    for (int i = 0; i < steps; i++) if (a.has().get(i) && c.has().get(i)) put(out, i, f.applyAsDouble(a.values()[i], c.values()[i]), filter, a.values()[i]);
                    rows.add(out);
                }
            } else {
                boolean numberLeft = l instanceof Value.Scalar;
                double[] number = ((Value.Scalar) (numberLeft ? l : r)).values();
                for (Row a : ((Value.Vector) (numberLeft ? r : l)).rows()) {
                    Row out = new Row(filter ? a.labels() : a.labels().dropName(), steps);
                    for (int i = 0; i < steps; i++) {
                        if (!a.has().get(i)) continue;
                        double v = a.values()[i];
                        put(out, i, numberLeft ? f.applyAsDouble(number[i], v) : f.applyAsDouble(v, number[i]), filter, v);
                    }
                    rows.add(out);
                }
            }
            rows.removeIf(row -> row.has().isEmpty());
            return new Value.Vector(distinct(rows));
        }

        /** A comparison without 'bool' is a filter: it keeps the left value where it holds. That is what makes {@code x > 5} an alert rule. */
        private static void put(Row out, int step, double result, boolean filter, double original) {
            if (!filter) out.set(step, result);
            else if (result != 0) out.set(step, original);
        }

        private static void unique(Map<Labels, Row> side, Labels key, Row row, String name) {
            if (side.put(key, row) != null)
                throw new QueryException("several series on the " + name + " side match " + key + "; aggregate them first or list more labels in on()");
        }

        private static Labels key(Expr.Binary b, Row r) {
            if (b.on() == null) return r.labels().dropName();
            return b.ignoring() ? r.labels().dropName().drop(b.on()) : r.labels().keep(b.on());
        }

        private static List<Row> sets(Expr.Binary b, List<Row> left, List<Row> right, int steps) {
            boolean or = b.op().equals("or");
            Map<Labels, BitSet> present = new HashMap<>();
            for (Row r : or ? left : right) present.computeIfAbsent(key(b, r), k -> new BitSet(steps)).or(r.has());
            List<Row> out = new ArrayList<>(or ? left : List.of());
            for (Row r : or ? right : left) {
                BitSet other = present.getOrDefault(key(b, r), new BitSet()), has = (BitSet) r.has().clone();
                if (b.op().equals("and")) has.and(other);
                else has.andNot(other);
                if (!has.isEmpty()) out.add(new Row(r.labels(), r.values(), has));
            }
            return distinct(out);
        }

        private static DoubleBinaryOperator operator(String op) {
            return switch (op) {
                case "+" -> Double::sum;
                case "-" -> (a, b) -> a - b;
                case "*" -> (a, b) -> a * b;
                case "/" -> (a, b) -> a / b;
                case "%" -> (a, b) -> a % b;
                case "==" -> (a, b) -> a == b ? 1 : 0;
                case "!=" -> (a, b) -> a != b ? 1 : 0;
                case ">" -> (a, b) -> a > b ? 1 : 0;
                case "<" -> (a, b) -> a < b ? 1 : 0;
                case ">=" -> (a, b) -> a >= b ? 1 : 0;
                case "<=" -> (a, b) -> a <= b ? 1 : 0;
                default -> throw new QueryException("unknown operator " + op);
            };
        }
    }
}
