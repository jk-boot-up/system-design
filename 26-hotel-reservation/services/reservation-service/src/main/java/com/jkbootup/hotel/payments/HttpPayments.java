package com.jkbootup.hotel.payments;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Talks to the provider. Every failure that leaves room for doubt becomes UNKNOWN, never DECLINED: calling a lost answer "declined" would
 * give the room away although the guest has paid.
 */
public final class HttpPayments implements Payments {
    private final HttpClient http;
    private final String base;
    private final Duration timeout;
    private final JsonMapper json;

    public HttpPayments(String base, Duration timeout, JsonMapper json) {
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).version(HttpClient.Version.HTTP_1_1).build();
        this.base = base;
        this.timeout = timeout;
        this.json = json;
    }

    @Override public Result charge(String key, long amountCents, String currency, String token) {
        return result(post("/charges", "key=" + key + "&amountCents=" + amountCents + "&currency=" + currency + "&token=" + token));
    }

    @Override public Result settle(String key) { return result(post("/charges/" + key + "/void", "")); }

    @Override public boolean refund(String key, long cents) {
        return post("/charges/" + key + "/refund", "cents=" + cents).map(n -> "REFUNDED".equals(n.path("status").asString(""))).orElse(false);
    }

    private static Result result(Optional<JsonNode> answer) {
        return answer.map(n -> switch (n.path("status").asString("")) {
            case "APPROVED", "REFUNDED" -> new Result(Outcome.APPROVED, n.path("reference").asString(""));
            case "DECLINED" -> new Result(Outcome.DECLINED, null);
            case "VOIDED" -> new Result(Outcome.VOIDED, null);
            default -> Result.UNKNOWN;
        }).orElse(Result.UNKNOWN);
    }

    private Optional<JsonNode> post(String path, String form) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        try {
            HttpResponse<String> r = http.send(request, HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200 ? Optional.of(json.readTree(r.body())) : Optional.empty();
        } catch (IOException | JacksonException e) { return Optional.empty(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return Optional.empty(); }
    }
}
