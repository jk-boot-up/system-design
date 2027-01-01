package com.jkbootup.metrics.query;

import java.util.List;

/** What an expression evaluates to, over all steps at once. */
public sealed interface Value {
    record Scalar(double[] values) implements Value {
    }

    record Vector(List<Row> rows) implements Value {
    }
}
