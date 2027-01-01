package com.jkbootup.payment.provider;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.json.JsonMapper;

/** Delivers signed events until the other side says 200: ten attempts with doubling pauses. The card decides about delays, repeats and order. */
final class Webhooks {
    private final List<String> urls;
    private final String secret;
    private final long delayMillis;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();
    private final ScheduledExecutorService timer = Executors.newScheduledThreadPool(1, Thread.ofPlatform().daemon().name("webhooks").factory());
    // 32 deliveries at a time. What waits is a small object in this queue and not a thread with a stack: under load thousands wait.
    private final ExecutorService senders = Executors.newFixedThreadPool(32, Thread.ofVirtual().factory());
    private final AtomicInteger next = new AtomicInteger();
    final AtomicLong delivered = new AtomicLong();
    private final JsonMapper json;

    Webhooks(List<String> urls, String secret, long delayMillis, JsonMapper json) { this.urls = urls; this.secret = secret; this.delayMillis = delayMillis; this.json = json; }

    void announce(Provider.Operation op) {
        if (urls.isEmpty() || op.card() == TestCard.LOST_CAPTURE && op.request().type().equals("CAPTURE")) return;
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("id", "evt_" + UUID.randomUUID());
        String what = switch (op.request().type()) { case "AUTHORIZE" -> "authorization"; case "CAPTURE" -> "capture"; case "VOID" -> "void"; default -> "refund"; };
        event.put("type", what + (op.succeeded() ? ".succeeded" : ".failed"));
        event.put("createdAt", op.atMillis());
        event.put("operationKey", op.key());
        event.put("amount", op.request().amount());
        event.put("currency", op.request().currency());
        if (op.succeeded()) event.put("providerRef", op.providerRef()); else event.put("code", op.code());
        String body = json.writeValueAsString(event);
        if (op.card() == TestCard.WEBHOOKS_REVERSED) {
            // The authorization's event leaves last although it happened before the capture; each event goes out three times.
            long wait = op.request().type().equals("AUTHORIZE") ? 3000 : 1000;
            for (int copy = 0; copy < 3; copy++) later(body, 1, wait + copy * 150L);
        } else later(body, 1, op.card() == TestCard.ANSWERS_TOO_LATE ? 20_000 : delayMillis);       // so late that asking again is what helps
    }

    private void later(String body, int attempt, long millis) {
        timer.schedule(() -> { senders.execute(() -> deliver(body, attempt)); }, millis, TimeUnit.MILLISECONDS);
    }

    private void deliver(String body, int attempt) {
        boolean ok = false;
        try {
            String t = Long.toString(System.currentTimeMillis() / 1000);
            String url = urls.get(Math.floorMod(next.getAndIncrement(), urls.size()));             // the next attempt goes to the next node
            var r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).header("Content-Type", "application/json")
                    .header("Provider-Signature", "t=" + t + ",v1=" + sign(secret, t + "." + body)).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.discarding());
            ok = r.statusCode() == 200;
        } catch (Exception e) {
            // not reachable: the same as a bad answer
        }
        if (ok) delivered.incrementAndGet();
        else if (attempt < 10) later(body, attempt + 1, 500L << (attempt - 1));
    }

    static String sign(String secret, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
}
