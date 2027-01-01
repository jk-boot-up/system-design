package com.jkbootup.auction.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** POST with a signature over time and body, so that nobody else on the network can order a payment or replay an old order. */
public final class HttpHandoverClient implements HandoverClient {
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();
    private final URI target;
    private final byte[] secret;
    private final Clock clock;

    public HttpHandoverClient(URI base, String secret, Clock clock) {
        if (secret == null || secret.length() < 32) throw new IllegalStateException("auction.handover-secret needs at least 32 characters");
        this.target = base.resolve("/internal/v1/settlements");
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    @Override public void deliver(String orderJson) throws IOException, InterruptedException {
        String at = Long.toString(clock.instant().getEpochSecond());
        var request = HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(5)).header("Content-Type", "application/json")
            .header("X-Handover-Time", at).header("X-Handover-Signature", sign(secret, at, orderJson))
            .POST(HttpRequest.BodyPublishers.ofString(orderJson)).build();
        int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        if (status / 100 != 2) throw new IOException("settlement service answered " + status);
    }

    public static String sign(byte[] secret, String at, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((at + "." + body).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
