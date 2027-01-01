package com.jkbootup.auction.api;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Small signed tokens "user.expiry.signature", and the aliases under which bidders appear to each other. */
public final class Tokens {
    private final byte[] secret;
    private final Duration ttl;
    private final Clock clock;

    public Tokens(String secret, Duration ttl, Clock clock) {
        if (secret == null || secret.length() < 32) throw new IllegalStateException("auction.token-secret needs at least 32 characters");
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttl = ttl;
        this.clock = clock;
    }

    public String issue(String user) {
        String body = user + "." + clock.instant().plus(ttl).getEpochSecond();
        return body + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(mac("token:" + body));
    }

    public Optional<String> user(String token) {
        String[] parts = token.split("\\.");
        if (parts.length != 3) return Optional.empty();
        try {
            byte[] given = Base64.getUrlDecoder().decode(parts[2]);
            if (!MessageDigest.isEqual(given, mac("token:" + parts[0] + "." + parts[1]))) return Optional.empty();
            return Long.parseLong(parts[1]) > clock.instant().getEpochSecond() ? Optional.of(parts[0]) : Optional.empty();
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    /** The same person has the same alias within one auction and a different one in the next, so nobody can be followed around. */
    public String alias(long auctionId, String user) {
        return user == null ? null : "Bidder " + HexFormat.of().withUpperCase().formatHex(mac("alias:" + auctionId + ":" + user), 0, 3);
    }

    private byte[] mac(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
