package com.jkbootup.metrics.storage;

/** What a query is going to compute, so that a downsampled block can answer with the right one of its aggregates. */
public enum Want {
    /** Values to show or compare: the last one of each window. */
    VALUES,
    /** Points whose sum is the sum of all samples. */
    SUM,
    /** Points whose sum is the number of samples. */
    COUNT,
    MIN,
    MAX,
    /** Points of a counter whose increase, resets included, is the increase of the raw samples. */
    COUNTER
}
