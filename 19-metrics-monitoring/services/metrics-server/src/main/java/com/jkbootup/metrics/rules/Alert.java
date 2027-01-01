package com.jkbootup.metrics.rules;

import com.jkbootup.metrics.model.Labels;

import java.util.Map;

/** One alert as it is at the moment: a rule and one set of labels for which its condition holds or held. */
public record Alert(Labels labels, Map<String, String> annotations, State state, long activeSince, long firedAt, long resolvedAt, long lastTrue, double value) {
    public enum State {
        /** The condition holds, but not yet for as long as the rule demands. Nobody is told. */
        PENDING,
        FIRING,
        /** It fired and is over. Kept for a while, so that the news of its end is delivered even if the router was away. */
        RESOLVED
    }
}
