package com.jkbootup.judge.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Signed tokens that carry a user name and an end time: "name.expiry.signature". A stand-in for a login service, small enough to read. */
public final class Tokens {
    private final byte[] secret;
    private final Duration ttl;
    private final Clock clock;

    public Tokens(String secret, Duration ttl, Clock clock) {
        if (secret == null || secret.length() < 32) throw new IllegalStateException("the token secret needs at least 32 characters");
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttl = ttl;
        this.clock = clock;
    }

    public String issue(String user) {
        String body = b64(user.getBytes(StandardCharsets.UTF_8)) + "." + clock.instant().plus(ttl).getEpochSecond();
        return body + "." + b64(sign(body));
    }

    public Optional<String> user(String token) {
        int cut = token.lastIndexOf('.');
        if (cut < 0) return Optional.empty();
        String body = token.substring(0, cut);
        try {
            if (!MessageDigest.isEqual(sign(body), Base64.getUrlDecoder().decode(token.substring(cut + 1)))) return Optional.empty();
            String[] parts = body.split("\\.");
            if (parts.length != 2 || Long.parseLong(parts[1]) < clock.instant().getEpochSecond()) return Optional.empty();
            return Optional.of(new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private byte[] sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String b64(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
}
