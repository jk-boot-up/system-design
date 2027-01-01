package com.jkbootup.leaderboard.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Small signed notes: {@code base64url(purpose|expiry|content).base64url(HMAC-SHA256)}. The purpose is part of what is signed, so a run ticket can never be
 * used as a sign-in token.
 */
public final class SignedTokens {
    private static final Base64.Encoder ENCODE = Base64.getUrlEncoder().withoutPadding();
    private final SecretKeySpec secret;
    private final Clock clock;

    public SignedTokens(String secret, Clock clock) {
        if (secret == null || secret.length() < 32) throw new IllegalArgumentException("the token secret must have at least 32 characters");
        this.secret = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.clock = clock;
    }

    public String issue(String purpose, String content, Duration ttl) {
        String body = ENCODE.encodeToString((purpose + "|" + clock.instant().plus(ttl).toEpochMilli() + "|" + content).getBytes(StandardCharsets.UTF_8));
        return body + "." + ENCODE.encodeToString(sign(body));
    }

    /** @return the content, or empty when the note is forged, expired, damaged or meant for something else */
    public Optional<String> open(String purpose, String token) {
        int dot = token == null ? -1 : token.indexOf('.');
        if (dot < 1) return Optional.empty();
        try {
            byte[] given = Base64.getUrlDecoder().decode(token.substring(dot + 1));
            if (!MessageDigest.isEqual(sign(token.substring(0, dot)), given)) return Optional.empty();       // compares in constant time
            String[] parts = new String(Base64.getUrlDecoder().decode(token.substring(0, dot)), StandardCharsets.UTF_8).split("\\|", 3);
            boolean good = parts.length == 3 && parts[0].equals(purpose) && clock.instant().isBefore(Instant.ofEpochMilli(Long.parseLong(parts[1])));
            return good ? Optional.of(parts[2]) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private byte[] sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(secret);
            return mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
