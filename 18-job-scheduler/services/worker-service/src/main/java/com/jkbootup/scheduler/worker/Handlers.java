package com.jkbootup.scheduler.worker;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;

/** The handlers of the demo worker. A real worker brings its own; the scheduler only knows their names. */
final class Handlers {
    private Handlers() {}

    static Map<String, Handler> all(String workerId, String targetUrl) {
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();
        Map<String, Handler> m = new TreeMap<>();
        m.put("noop", t -> { });
        m.put("sleep", t -> Thread.sleep(number(t.payload(), "ms", 1_000)));
        m.put("flaky", t -> {
            int failures = (int) number(t.payload(), "failures", 1);
            if (t.attempt() <= failures) throw new IllegalStateException("planned failure on attempt " + t.attempt() + " of " + t.maxAttempts());
        });
        m.put("fail", t -> { throw new Handler.Permanent("this input can never work"); });
        // Takes a while, then writes one value. The address of the target is configuration, never payload: a job owner must not be able to point a worker
        // at addresses inside the network.
        m.put("record", t -> {
            JsonNode p = t.payload();
            String name = p.path("resource").asString("");
            if (!name.matches("[A-Za-z0-9._-]{1,100}")) throw new Handler.Permanent("payload.resource is missing or bad");
            work(number(p, "workMs", 0), p.path("ignoresInterrupts").asBoolean(false));
            HttpRequest.Builder r = HttpRequest.newBuilder(URI.create(targetUrl + "/records/" + name)).timeout(Duration.ofSeconds(5)).header("Idempotency-Key", t.effectKey());
            if (p.path("fenced").asBoolean(true)) r.header("Fencing-Token", Long.toString(t.fencingToken()));
            String value = p.path("value").asString("written") + " by " + workerId;
            HttpResponse<String> a = http.send(r.PUT(HttpRequest.BodyPublishers.ofString(value)).build(), HttpResponse.BodyHandlers.ofString());
            if (a.statusCode() == 409) throw new Handler.Permanent("the target refused token " + t.fencingToken() + ": a newer attempt has written");
            if (a.statusCode() != 200) throw new IllegalStateException("the target answered " + a.statusCode());
        });
        return m;
    }

    /** {@code ignoresInterrupts} plays the kind of code that cannot be stopped from outside, such as a blocking native call. */
    private static void work(long ms, boolean ignoresInterrupts) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofMillis(ms).toNanos();
        while (end - System.nanoTime() > 0) {
            try { Thread.sleep(Duration.ofNanos(Math.max(1, end - System.nanoTime()))); }
            catch (InterruptedException e) { if (!ignoresInterrupts) throw e; }
        }
    }

    private static long number(JsonNode p, String field, long otherwise) {
        long v = p.path(field).asLong(otherwise);
        return Math.clamp(v, 0, 600_000);
    }
}
