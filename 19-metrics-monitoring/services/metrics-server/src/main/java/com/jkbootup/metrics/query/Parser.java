package com.jkbootup.metrics.query;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Matcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Turns the text of a query into a tree. The language is a subset of PromQL with the same meaning, so that queries and dashboards
 * can move to and from Prometheus, and so that a real Prometheus can check our answers (see {@code PrometheusYardstickIT}).
 *
 * <pre>
 *   expr       := unary { operator [bool] [on|ignoring (labels)] unary }        weakest: or, and/unless, comparison, + -, * / %
 *   unary      := [-] primary
 *   primary    := number | ( expr ) | aggregate | function ( args ) | selector
 *   aggregate  := op [by|without (labels)] ( [param ,] expr ) [by|without (labels)]
 *   selector   := name [{matchers}] [ [duration] ] [offset duration]
 * </pre>
 */
public final class Parser {
    static final Set<String> AGGREGATES = Set.of("sum", "avg", "min", "max", "count", "topk", "bottomk", "quantile");
    /** Function name to number of arguments. */
    static final Map<String, Integer> FUNCTIONS = Map.ofEntries(Map.entry("rate", 1), Map.entry("increase", 1), Map.entry("irate", 1),
            Map.entry("delta", 1), Map.entry("avg_over_time", 1), Map.entry("min_over_time", 1), Map.entry("max_over_time", 1),
            Map.entry("sum_over_time", 1), Map.entry("count_over_time", 1), Map.entry("last_over_time", 1), Map.entry("histogram_quantile", 2),
            Map.entry("absent", 1), Map.entry("abs", 1), Map.entry("time", 0));
    private static final Map<String, Integer> PRECEDENCE = Map.ofEntries(Map.entry("or", 1), Map.entry("and", 2), Map.entry("unless", 2),
            Map.entry("==", 3), Map.entry("!=", 3), Map.entry(">", 3), Map.entry("<", 3), Map.entry(">=", 3), Map.entry("<=", 3),
            Map.entry("+", 4), Map.entry("-", 4), Map.entry("*", 5), Map.entry("/", 5), Map.entry("%", 5));
    private static final Pattern TOKEN = Pattern.compile("""
            \\s*(?:#[^\\n]*\\n?\\s*)*(?:(?<duration>\\d+(?:ms|[smhdw])(?:\\d+(?:ms|[smhdw]))*)(?![A-Za-z0-9_])\
            |(?<number>(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?)\
            |(?<name>[A-Za-z_:][A-Za-z0-9_:]*)\
            |(?<string>"(?:[^"\\\\]|\\\\.)*"|'(?:[^'\\\\]|\\\\.)*')\
            |(?<op>=~|!~|==|!=|>=|<=|[-+*/%<>=(){}\\[\\],]))""");
    private static final int MAX_DEPTH = 100;

    private enum Kind { DURATION, NUMBER, NAME, STRING, OP, END }

    private record Token(Kind kind, String text, int at) {
    }

    private final List<Token> tokens = new ArrayList<>();
    private int next, depth;

    private Parser(String text) {
        java.util.regex.Matcher m = TOKEN.matcher(text);
        int at = 0;
        while (at < text.length()) {
            if (text.substring(at).isBlank()) break;
            if (!m.region(at, text.length()).lookingAt()) throw new QueryException("unexpected character at position " + at + ": '" + text.charAt(at) + "'");
            for (Kind k : Kind.values()) {
                if (k == Kind.END) continue;
                String s = m.group(k.name().toLowerCase(java.util.Locale.ROOT));
                if (s != null) tokens.add(new Token(k, s, m.start(k.name().toLowerCase(java.util.Locale.ROOT))));
            }
            at = m.end();
        }
        tokens.add(new Token(Kind.END, "the end", text.length()));
    }

    public static Expr parse(String text) {
        if (text.length() > 10_000) throw new QueryException("the query is longer than 10000 characters");
        Parser p = new Parser(text);
        Expr e = p.expr(1);
        if (p.peek().kind != Kind.END) throw p.unexpected("an operator or the end");
        return e;
    }

    private Token peek() {
        return tokens.get(next);
    }

    private boolean at(String text) {
        Token t = peek();
        return (t.kind == Kind.OP || t.kind == Kind.NAME) && t.text.equals(text);
    }

    private boolean take(String text) {
        if (!at(text)) return false;
        next++;
        return true;
    }

    private void need(String text) {
        if (!take(text)) throw unexpected("'" + text + "'");
    }

    private Token need(Kind kind, String what) {
        if (peek().kind != kind) throw unexpected(what);
        return tokens.get(next++);
    }

    private QueryException unexpected(String wanted) {
        return new QueryException("expected " + wanted + " at position " + peek().at + ", found '" + peek().text + "'");
    }

    /** Precedence climbing: a loop per level, a recursion per operator that binds more tightly. All operators group to the left. */
    private Expr expr(int weakest) {
        if (++depth > MAX_DEPTH) throw new QueryException("the query is nested too deeply");
        Expr left = unary();
        while (true) {
            Token op = peek();
            Integer p = op.kind == Kind.OP || op.kind == Kind.NAME ? PRECEDENCE.get(op.text) : null;
            if (p == null || p < weakest) break;
            next++;
            boolean bool = take("bool"), ignoring = false;
            if (bool && p != 3) throw new QueryException("'bool' belongs to a comparison, not to '" + op.text + "'");
            List<String> on = null;
            if (at("on") || at("ignoring")) {
                ignoring = tokens.get(next++).text.equals("ignoring");
                on = labelList();
            }
            left = new Expr.Binary(op.text, left, expr(p + 1), bool, on, ignoring);
        }
        depth--;
        return left;
    }

    private Expr unary() {
        if (take("-")) return new Expr.Negate(unary());
        take("+");
        return primary();
    }

    private Expr primary() {
        Token t = peek();
        if (t.kind == Kind.NUMBER) {
            next++;
            return new Expr.Num(Double.parseDouble(t.text));
        }
        if (take("(")) {
            Expr e = expr(1);
            need(")");
            return e;
        }
        if (at("{")) return selector(null);
        if (t.kind != Kind.NAME) throw unexpected("a number, a metric or a function");
        next++;
        if (AGGREGATES.contains(t.text) && (at("(") || at("by") || at("without"))) return aggregate(t.text);
        if (at("(")) return call(t.text);
        if (t.text.equalsIgnoreCase("inf")) return new Expr.Num(Double.POSITIVE_INFINITY);
        if (t.text.equalsIgnoreCase("nan")) return new Expr.Num(Double.NaN);
        return selector(t.text);
    }

    private Expr call(String name) {
        Integer arity = FUNCTIONS.get(name);
        if (arity == null) throw new QueryException("unknown function '" + name + "'; known: " + new java.util.TreeSet<>(FUNCTIONS.keySet()));
        need("(");
        List<Expr> args = new ArrayList<>();
        while (!at(")")) {
            args.add(expr(1));
            if (!take(",")) break;
        }
        need(")");
        if (args.size() != arity) throw new QueryException(name + " takes " + arity + " argument(s), got " + args.size());
        return new Expr.Call(name, args);
    }

    private Expr aggregate(String op) {
        boolean without = false;
        List<String> labels = null;
        if (at("by") || at("without")) {
            without = tokens.get(next++).text.equals("without");
            labels = labelList();
        }
        need("(");
        Expr param = null, arg = expr(1);
        if (take(",")) {
            param = arg;
            arg = expr(1);
        }
        need(")");
        boolean wantsParam = op.equals("topk") || op.equals("bottomk") || op.equals("quantile");
        if (wantsParam != (param != null)) throw new QueryException(op + (wantsParam ? " needs a number before the vector" : " takes one argument"));
        if (labels == null && (at("by") || at("without"))) {
            without = tokens.get(next++).text.equals("without");
            labels = labelList();
        }
        return new Expr.Aggregate(op, without, labels == null ? List.of() : labels, param, arg);
    }

    private List<String> labelList() {
        need("(");
        List<String> out = new ArrayList<>();
        while (!at(")")) {
            out.add(need(Kind.NAME, "a label name").text);
            if (!take(",")) break;
        }
        need(")");
        return out;
    }

    private Expr selector(String metric) {
        List<Matcher> matchers = new ArrayList<>();
        if (metric != null) matchers.add(Matcher.eq(Labels.NAME, metric));
        if (take("{")) {
            while (!at("}")) {
                String name = need(Kind.NAME, "a label name").text;
                String op = need(Kind.OP, "one of = != =~ !~").text;
                Matcher.Op kind = switch (op) {
                    case "=" -> Matcher.Op.EQ;
                    case "!=" -> Matcher.Op.NE;
                    case "=~" -> Matcher.Op.RE;
                    case "!~" -> Matcher.Op.NRE;
                    default -> throw new QueryException("'" + op + "' does not compare labels; use = != =~ !~");
                };
                String value = unquote(need(Kind.STRING, "a quoted value").text);
                try {
                    matchers.add(new Matcher(name, kind, value));
                } catch (PatternSyntaxException e) {
                    throw new QueryException("bad regular expression \"" + value + "\": " + e.getDescription());
                }
                if (!take(",")) break;
            }
            need("}");
        }
        // Without this rule {} or {env!="x"} would read the whole store by accident.
        if (matchers.stream().allMatch(m -> m.matches(""))) throw new QueryException("a selector needs a metric name or a matcher that does not accept an empty value");
        long range = 0, offset = 0;
        if (take("[")) {
            range = Durations.millis(need(Kind.DURATION, "a duration such as 5m").text);
            if (range == 0) throw new QueryException("the range must be longer than zero");
            need("]");
        }
        if (take("offset")) offset = Durations.millis(need(Kind.DURATION, "a duration such as 1h").text);
        return new Expr.Selector(matchers, range, offset);
    }

    private static String unquote(String quoted) {
        StringBuilder b = new StringBuilder();
        for (int i = 1; i < quoted.length() - 1; i++) {
            char c = quoted.charAt(i);
            if (c == '\\') {
                c = quoted.charAt(++i);
                b.append(switch (c) {
                    case 'n' -> '\n';
                    case 't' -> '\t';
                    default -> c;
                });
            } else b.append(c);
        }
        return b.toString();
    }
}
