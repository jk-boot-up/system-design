package com.jkbootup.metrics.query;

import com.jkbootup.metrics.model.Labels;

import java.util.BitSet;

/** One series of a result, with one place per step. {@code has} tells "no value here" from "the value is not a number". */
public record Row(Labels labels, double[] values, BitSet has) {
    Row(Labels labels, int steps) {
        this(labels, new double[steps], new BitSet(steps));
    }

    void set(int step, double v) {
        values[step] = v;
        has.set(step);
    }

    Row relabel(Labels l) {
        return new Row(l, values, has);
    }
}
