package com.jkbootup.metrics.query;

import com.jkbootup.metrics.model.Matcher;

import java.util.List;

/** The syntax tree of a query. */
public sealed interface Expr {
    record Num(double value) implements Expr {
    }

    /** {@code http_requests_total{job="shop"}[5m] offset 1h}; {@code rangeMs} is 0 without square brackets. */
    record Selector(List<Matcher> matchers, long rangeMs, long offsetMs) implements Expr {
    }

    record Call(String function, List<Expr> args) implements Expr {
    }

    /** {@code sum by (job) (…)}; {@code without} turns the list into the labels to drop. {@code param} is the k of topk. */
    record Aggregate(String op, boolean without, List<String> labels, Expr param, Expr arg) implements Expr {
    }

    /** {@code on} is null when all labels must agree; else it lists the labels to compare, or with {@code ignoring} those to skip. */
    record Binary(String op, Expr left, Expr right, boolean bool, List<String> on, boolean ignoring) implements Expr {
    }

    record Negate(Expr arg) implements Expr {
    }
}
