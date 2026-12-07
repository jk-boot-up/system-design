package com.jkbootup.typeahead.core;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Minimal signed access token: {@code base64url(userId) . expiryEpochSeconds . base64url(HMAC-SHA256)}. Stands in for the identity
 * provider's JWT in this repository; verification is constant-time and rejects expired or tampered tokens.
 */
public final class TokenService {
    public static final Pattern USER = Pattern.compile("[A-Za-z0-9._@-]{1,64}");

    private final byte[] key;
    private final Clock clock;
    private final Duration ttl;

    public TokenService(String secret, Duration ttl, Clock clock) {
        this.key = secret.getBytes(StandardCharsets.UTF_8);
        this.ttl = ttl;
        this.clock = clock;
    }

    public String issue(String userId) {
        if (!USER.matcher(userId).matches()) throw new IllegalArgumentException("invalid user id");
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(userId.getBytes(StandardCharsets.UTF_8)) + "." + clock.instant().plus(ttl).getEpochSecond();
        return payload + "." + sign(payload);
    }

    public Optional<String> verify(String token) {
        if (token == null) return Optional.empty();
        String[] p = token.split("\\.");
        if (p.length != 3) return Optional.empty();
        String payload = p[0] + "." + p[1];
        if (!MessageDigest.isEqual(sign(payload).getBytes(StandardCharsets.US_ASCII), p[2].getBytes(StandardCharsets.US_ASCII))) return Optional.empty();
        try {
            if (Long.parseLong(p[1]) <= clock.instant().getEpochSecond()) return Optional.empty();
            String user = new String(Base64.getUrlDecoder().decode(p[0]), StandardCharsets.UTF_8);
            return USER.matcher(user).matches() ? Optional.of(user) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private String sign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }
}
