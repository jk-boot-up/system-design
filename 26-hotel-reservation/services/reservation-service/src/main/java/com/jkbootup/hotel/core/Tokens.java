package com.jkbootup.hotel.core;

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

/** Signed bearer tokens: name, role and end of validity, with an HMAC-SHA-256 signature. In production the identity provider issues them. */
public final class Tokens {
    public enum Role { GUEST, STAFF }

    public record Caller(String name, Role role) {}

    public static final Pattern NAME = Pattern.compile("[A-Za-z0-9._@-]{1,64}");
    private final byte[] secret;
    private final Duration ttl;
    private final Clock clock;

    public Tokens(String secret, Duration ttl, Clock clock) {
        if (secret == null || secret.length() < 32) throw new IllegalArgumentException("the token secret must have at least 32 characters");
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttl = ttl;
        this.clock = clock;
    }

    public String issue(Caller c) {
        if (!NAME.matcher(c.name()).matches()) throw new IllegalArgumentException("name");
        String body = encode((c.name() + "|" + c.role() + "|" + clock.instant().plus(ttl).getEpochSecond()).getBytes(StandardCharsets.UTF_8));
        return body + "." + encode(sign(body));
    }

    public Optional<Caller> verify(String token) {
        try {
            int dot = token.indexOf('.');
            String body = token.substring(0, dot);
            // Compared in constant time, and before anything inside the token is believed.
            if (!MessageDigest.isEqual(sign(body), Base64.getUrlDecoder().decode(token.substring(dot + 1)))) return Optional.empty();
            String[] f = new String(Base64.getUrlDecoder().decode(body), StandardCharsets.UTF_8).split("\\|");
            return Long.parseLong(f[2]) > clock.instant().getEpochSecond() ? Optional.of(new Caller(f[0], Role.valueOf(f[1]))) : Optional.empty();
        } catch (RuntimeException e) { return Optional.empty(); }
    }

    private static String encode(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }

    private byte[] sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
}
