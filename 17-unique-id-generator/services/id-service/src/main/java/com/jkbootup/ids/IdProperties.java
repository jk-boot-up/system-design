package com.jkbootup.ids;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("ids")
public record IdProperties(Duration lease, Duration renewEvery, Duration drift, Duration maxWait, int maxBatch, long rangeMin, long rangeMax,
                           Duration rangeTarget, String operatorKey, String codeKeys, boolean lab) {
    public IdProperties {
        if (lease.compareTo(renewEvery.multipliedBy(3)) < 0)
            throw new IllegalArgumentException("ids.lease must be at least three times ids.renew-every, or one lost renewal stops the node");
        if (maxBatch < 1 || maxBatch > 100_000) throw new IllegalArgumentException("ids.max-batch must be 1 to 100000");
        // A batch may need several milliseconds of identifier time at once; that has to fit into the drift budget.
        if (maxBatch / 4096 + 1 > drift.toMillis()) throw new IllegalArgumentException("ids.drift is too small for ids.max-batch");
        if (rangeMin < 1 || rangeMax < rangeMin) throw new IllegalArgumentException("ids.range-min and ids.range-max are out of order");
    }
}
