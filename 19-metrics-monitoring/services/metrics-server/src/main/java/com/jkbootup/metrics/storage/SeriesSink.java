package com.jkbootup.metrics.storage;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Points;

/** Collects the samples of a query. Sources are asked in time order, so each only appends to the points of a series. */
interface SeriesSink {
    Points pointsOf(Labels labels);

    /** Called after a source filled in a series; the place to enforce the sample limit of a query. */
    void done(Labels labels, Points points);
}
