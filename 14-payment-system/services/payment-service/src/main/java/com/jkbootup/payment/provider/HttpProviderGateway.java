package com.jkbootup.payment.provider;

import com.jkbootup.payment.core.OperationType;
import com.jkbootup.payment.core.Reconciler;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calls the provider over HTTP. Two limits protect this service from a slow provider: a time limit on each call, and a number of calls that may
 * be open at once. When all places are taken the answer is Unknown straight away: the operation is stored, recovery does it later.
 */
public final class HttpProviderGateway implements ProviderGateway {
    private final HttpClient http;
    private final String base;
    private final String apiKey;
    private final Duration timeout;
    private final Semaphore places;
    private final JsonMapper json;
    private final MeterRegistry meters;

    public HttpProviderGateway(String base, String apiKey, Duration timeout, int maxConcurrent, JsonMapper json, MeterRegistry meters) {
        if (apiKey == null || apiKey.isBlank()) throw new IllegalStateException("PROVIDER_API_KEY is not set");
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(timeout).build();
        this.base = base;
        this.apiKey = apiKey;
        this.timeout = timeout;
        this.places = new Semaphore(maxConcurrent);
        this.json = json;
        this.meters = meters;
        meters.gauge("payment.provider.places.free", places, Semaphore::availablePermits);
    }

    @Override public Answer execute(Command c) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", c.type().name());
        body.put("amount", c.amount());
        body.put("currency", c.currency());
        if (c.type() == OperationType.AUTHORIZE) body.put("cardToken", c.cardToken());
        else body.put("chargeRef", c.chargeRef());
        HttpRequest request = request("/v1/operations").header("Content-Type", "application/json").header("Idempotency-Key", c.operationId().toString())
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        return call(c.type().name(), request, false);
    }

    @Override public Answer lookup(UUID operationId) {
        return call("LOOKUP", request("/v1/operations/" + operationId).GET().build(), true);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout).header("Authorization", "Bearer " + apiKey);
    }

    private Answer call(String what, HttpRequest request, boolean lookup) {
        if (!places.tryAcquire()) return count(what, new Answer.Unknown("no_free_place"));
        long start = System.nanoTime();
        Answer answer;
        try {
            answer = read(http.send(request, HttpResponse.BodyHandlers.ofString()), lookup);
        } catch (ConnectException e) {
            answer = new Answer.Unknown("not_reachable");
        } catch (IOException | JacksonException e) {
            answer = new Answer.Unknown(e instanceof java.net.http.HttpTimeoutException ? "timeout" : "broken_answer");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            answer = new Answer.Unknown("interrupted");
        } finally {
            places.release();
        }
        meters.timer("payment.provider.call", "operation", what).record(Duration.ofNanos(System.nanoTime() - start));
        return count(what, answer);
    }

    /** 200: a certain answer, good or bad. Anything else, also a 4xx that we do not understand, proves nothing about the money. */
    private Answer read(HttpResponse<String> r, boolean lookup) {
        if (lookup && r.statusCode() == 404) return new Answer.NeverSeen();
        if (r.statusCode() != 200) return new Answer.Unknown("http_" + r.statusCode());
        JsonNode n = json.readTree(r.body());
        return switch (n.path("status").asString("")) {
            case "succeeded" -> new Answer.Succeeded(n.path("providerRef").asString(), n.path("amount").asLong());
            case "failed" -> new Answer.Failed(n.path("code").asString("unspecified"));
            default -> new Answer.Unknown("status_not_understood");
        };
    }

    private Answer count(String what, Answer a) {
        String result = switch (a) {
            case Answer.Succeeded _ -> "succeeded";
            case Answer.Failed _ -> "failed";
            case Answer.Unknown u -> u.why();
            case Answer.NeverSeen _ -> "never_seen";
        };
        meters.counter("payment.provider.answers", "operation", what, "result", result).increment();
        return a;
    }

    /** CSV with a header and a last line {@code end,<number of rows>}. Without that line the file was cut off, and half a report is worse than none. */
    @Override public List<Reconciler.Row> settlementReport(LocalDate day) {
        try {
            var r = http.send(HttpRequest.newBuilder(request("/v1/settlements/" + day).GET().build(), (_, _) -> true).timeout(Duration.ofSeconds(30)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) throw new ReportUnavailable("the provider answered " + r.statusCode(), null);
            return parse(r.body());
        } catch (IOException e) {
            throw new ReportUnavailable("the settlement report of " + day + " could not be fetched", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ReportUnavailable("interrupted", e);
        }
    }

    static List<Reconciler.Row> parse(String csv) {
        String[] lines = csv.strip().split("\\R");
        String[] last = lines[lines.length - 1].split(",");
        int rows = lines.length - 2;
        if (rows < 0 || !lines[0].equals("provider_ref,operation_key,type,gross_minor,fee_minor,currency") || !last[0].equals("end") || last.length != 2 || !last[1].equals(String.valueOf(rows)))
            throw new ReportUnavailable("the settlement report is incomplete", null);
        List<Reconciler.Row> out = new ArrayList<>(rows);
        try {
            for (int i = 1; i <= rows; i++) {
                String[] f = lines[i].split(",", -1);
                out.add(new Reconciler.Row(f[0], f[1], OperationType.valueOf(f[2]), Long.parseLong(f[3]), Long.parseLong(f[4]), f[5]));
            }
        } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException e) {
            throw new ReportUnavailable("the settlement report cannot be read", e);
        }
        return out;
    }
}
