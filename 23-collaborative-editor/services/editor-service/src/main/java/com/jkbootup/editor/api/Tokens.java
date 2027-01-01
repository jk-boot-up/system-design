package com.jkbootup.editor.api;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;
import java.util.function.LongSupplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** A signed "this is ada until ten o'clock". Stands in for the tokens of a real identity provider. */
public final class Tokens {
    private static final Base64.Encoder TO_TEXT = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder FROM_TEXT = Base64.getUrlDecoder();

    private final SecretKeySpec key;
    private final long ttlMillis;
    private final LongSupplier clock;

    public Tokens(String secret, long ttlMillis, LongSupplier clock) {
        if (secret == null || secret.length() < 32) throw new IllegalArgumentException("EDITOR_TOKEN_SECRET must have at least 32 characters");
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.ttlMillis = ttlMillis;
        this.clock = clock;
    }

    public String issue(String user) {
        String body = TO_TEXT.encodeToString((clock.getAsLong() + ttlMillis + "|" + user).getBytes(StandardCharsets.UTF_8));
        return body + "." + TO_TEXT.encodeToString(sign(body));
    }

    public Optional<String> user(String token) {
        int dot = token == null ? -1 : token.indexOf('.');
        if (dot < 0) return Optional.empty();
        try {
            String body = token.substring(0, dot);
            if (!MessageDigest.isEqual(sign(body), FROM_TEXT.decode(token.substring(dot + 1)))) return Optional.empty();
            String text = new String(FROM_TEXT.decode(body), StandardCharsets.UTF_8);
            int bar = text.indexOf('|');
            return Long.parseLong(text.substring(0, bar)) > clock.getAsLong() ? Optional.of(text.substring(bar + 1)) : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private byte[] sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(body.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
