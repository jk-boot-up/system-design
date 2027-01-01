package com.jkbootup.proximity.friends;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** A signed token "user.expiry.signature". It stands in for the token of an identity provider; the check takes the same time for every wrong signature. */
public final class Tokens {
    private static final Pattern USER = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final SecretKeySpec key;
    private final Duration ttl;
    private final Clock clock;

    public Tokens(String secret, Duration ttl, Clock clock) {
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.ttl = ttl;
        this.clock = clock;
    }

    public String issue(String user) {
        if (user == null || !USER.matcher(user).matches()) throw new IllegalArgumentException("a user id has 1 to 64 letters, digits, - or _");
        String body = user + "." + clock.instant().plus(ttl).getEpochSecond();
        return body + "." + sign(body);
    }

    public Optional<String> verify(String token) {
        if (token == null) return Optional.empty();
        String[] p = token.split("\\.", -1);
        if (p.length != 3 || !USER.matcher(p[0]).matches() || !p[1].matches("[0-9]{1,12}")) return Optional.empty();
        boolean genuine = MessageDigest.isEqual(sign(p[0] + "." + p[1]).getBytes(StandardCharsets.UTF_8), p[2].getBytes(StandardCharsets.UTF_8));
        return genuine && Long.parseLong(p[1]) > clock.instant().getEpochSecond() ? Optional.of(p[0]) : Optional.empty();
    }

    private String sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
