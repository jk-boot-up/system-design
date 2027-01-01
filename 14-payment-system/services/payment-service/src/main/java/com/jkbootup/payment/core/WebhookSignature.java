package com.jkbootup.payment.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Checks the header {@code Provider-Signature: t=<epoch seconds>,v1=<hex HMAC-SHA256 of "t.body">}.
 *
 * <p>The time is part of what is signed, so a recorded message cannot be replayed a day later with a fresh time. Several secrets are accepted at
 * once: during a rotation both the old and the new one are valid, and no event is lost.
 */
public final class WebhookSignature {
    private final List<String> secrets;
    private final Duration tolerance;
    private final Clock clock;

    public WebhookSignature(List<String> secrets, Duration tolerance, Clock clock) {
        if (secrets.isEmpty() || secrets.stream().anyMatch(s -> s.length() < 16)) throw new IllegalArgumentException("webhook secrets need at least 16 characters");
        this.secrets = List.copyOf(secrets);
        this.tolerance = tolerance;
        this.clock = clock;
    }

    public boolean valid(String header, String body) {
        if (header == null) return false;
        String time = null, given = null;
        for (String part : header.split(",")) {
            String p = part.strip();
            if (p.startsWith("t=")) time = p.substring(2);
            else if (p.startsWith("v1=")) given = p.substring(3);
        }
        if (time == null || given == null || !time.matches("\\d{1,12}")) return false;
        long age = Math.abs(clock.instant().getEpochSecond() - Long.parseLong(time));
        if (age > tolerance.toSeconds()) return false;
        byte[] givenBytes = given.getBytes(StandardCharsets.UTF_8);
        boolean ok = false;
        // Constant-time comparison, and every secret is tried: the time taken says nothing about how close a guess was.
        for (String s : secrets) ok |= MessageDigest.isEqual(sign(s, time, body).getBytes(StandardCharsets.UTF_8), givenBytes);
        return ok;
    }

    public static String sign(String secret, String epochSeconds, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((epochSeconds + "." + body).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
