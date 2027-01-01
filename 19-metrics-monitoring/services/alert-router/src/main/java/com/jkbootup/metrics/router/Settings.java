package com.jkbootup.metrics.router;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Who is told what, and how often.
 *
 * @param replicaLabel     the label in which the twins of a highly available pair differ; it is removed, which makes their alerts equal
 * @param groupBy          alerts that agree in these labels travel in one message
 * @param groupWaitMs      how long the first alert of a group waits for company: a dead switch takes 40 machines with it within seconds
 * @param groupIntervalMs  the least time between two messages about a group whose alerts changed
 * @param repeatIntervalMs when nothing changed, how long until people are reminded
 * @param retryMs          the first pause after a failed delivery; it doubles each time up to {@code retryMaxMs}
 */
public record Settings(String replicaLabel, List<String> groupBy, long groupWaitMs, long groupIntervalMs, long repeatIntervalMs, long retryMs,
                       long retryMaxMs, Map<String, String> receivers, String defaultReceiver, List<Route> routes, List<Inhibition> inhibitions) {

    /** Alerts with all of these labels go to {@code receiver}. The routes are tried in order and the first that fits wins. */
    public record Route(Map<String, String> match, String receiver) {
    }

    /** While an alert like {@code source} fires, alerts like {@code target} with the same values of {@code equal} are kept quiet. */
    public record Inhibition(Map<String, String> source, Map<String, String> target, Set<String> equal) {
    }

    public Settings {
        if (!receivers.containsKey(defaultReceiver)) throw new IllegalArgumentException("the default receiver '" + defaultReceiver + "' is not defined");
        for (Route r : routes) if (!receivers.containsKey(r.receiver)) throw new IllegalArgumentException("a route names the unknown receiver '" + r.receiver + "'");
    }

    static boolean matches(Map<String, String> wanted, Map<String, String> labels) {
        return wanted.entrySet().stream().allMatch(e -> e.getValue().equals(labels.get(e.getKey())));
    }
}
