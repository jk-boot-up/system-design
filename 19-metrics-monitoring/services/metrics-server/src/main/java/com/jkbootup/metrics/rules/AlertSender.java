package com.jkbootup.metrics.rules;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jkbootup.metrics.model.Labels;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Tells the alert router which alerts fire and which are over. It repeats a firing alert again and again, each time with a new
 * {@code endsAt} a little ahead: when this server dies in the middle of an alert, the router sees the time pass and closes it.
 * Repeating also makes delivery reliable without a queue. What failed now is simply said again at the next evaluation.
 */
public final class AlertSender {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();
    private final List<URI> routers;
    private final long resendMs;
    private final Map<String, String> externalLabels;
    /** Per router and alert: when and in which state it was last delivered. */
    private final Map<URI, Map<Labels, String>> delivered = new HashMap<>();

    public AlertSender(List<String> routers, long resendMs, Map<String, String> externalLabels) {
        this.routers = routers.stream().map(URI::create).toList();
        this.resendMs = resendMs;
        this.externalLabels = externalLabels;
    }

    /** Returns the number of routers that could not be reached. */
    public int send(List<Alert> alerts, long now) throws InterruptedException {
        int failed = 0;
        for (URI router : routers) {
            Map<Labels, String> done = delivered.computeIfAbsent(router, r -> new HashMap<>());
            done.keySet().retainAll(alerts.stream().map(Alert::labels).toList());
            List<Map<String, Object>> due = new ArrayList<>();
            Map<Labels, String> marks = new HashMap<>();
            for (Alert a : alerts) {
                if (a.state() == Alert.State.PENDING) continue;
                String mark = a.state() + "@" + (a.state() == Alert.State.FIRING ? now / resendMs : a.resolvedAt());
                if (mark.equals(done.get(a.labels()))) continue;
                due.add(wire(a, now));
                marks.put(a.labels(), mark);
            }
            if (due.isEmpty()) continue;
            if (post(router, due)) done.putAll(marks);
            else failed++;
        }
        return failed;
    }

    private Map<String, Object> wire(Alert a, long now) {
        TreeMap<String, String> labels = a.labels().toMap();
        labels.putAll(externalLabels);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("labels", labels);
        m.put("annotations", a.annotations());
        m.put("startsAt", Instant.ofEpochMilli(a.firedAt()).toString());
        long ends = a.state() == Alert.State.FIRING ? now + 4 * resendMs : a.resolvedAt();
        m.put("endsAt", Instant.ofEpochMilli(ends).toString());
        return m;
    }

    private boolean post(URI router, Object body) throws InterruptedException {
        try {
            HttpRequest req = HttpRequest.newBuilder(router).timeout(Duration.ofSeconds(3)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build();
            return http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode() / 100 == 2;
        } catch (java.io.IOException e) {
            return false;
        }
    }
}
