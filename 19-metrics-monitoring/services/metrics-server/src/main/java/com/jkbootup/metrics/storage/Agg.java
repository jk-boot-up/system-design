package com.jkbootup.metrics.storage;

/**
 * What a stored chunk holds. RAW chunks hold samples as scraped. The others hold one number per window of a downsampled block.
 * They are chosen so that every one can be combined over any number of windows without the samples: that is why there is a SUM and
 * a COUNT but no average, and why a counter needs FIRST, LAST and INCREASE.
 */
public enum Agg {
    RAW, COUNT, SUM, MIN, MAX, FIRST, LAST, INCREASE;

    static final Agg[] ALL = values();
}
