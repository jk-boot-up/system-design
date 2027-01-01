package com.jkbootup.exchange.gateway.core;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * A small signed token: account, whether it is an operator, and when it ends. One algorithm and no header that could name another one.
 */
public final class Tokens {
    /** @param operator may fund accounts and halt an instrument */
    public record Caller(int account, boolean operator) {}

    private final byte[] secret;

    public Tokens(String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public String issue(Caller c, long expiresAtSecond) {
        String body = c.account() + "." + (c.operator() ? "op" : "member") + "." + expiresAtSecond;
        return body + "." + sign(body);
    }

    /** @return null when the token is wrong, changed or too old */
    public Caller check(String token, long nowSecond) {
        int cut = token == null || token.length() > 200 ? -1 : token.lastIndexOf('.');
        if (cut < 0) return null;
        String body = token.substring(0, cut);
        if (!MessageDigest.isEqual(sign(body).getBytes(StandardCharsets.UTF_8), token.substring(cut + 1).getBytes(StandardCharsets.UTF_8))) return null;
        String[] p = body.split("\\.");                                  // signed by us, so the form is right
        return Long.parseLong(p[2]) <= nowSecond ? null : new Caller(Integer.parseInt(p[0]), p[1].equals("op"));
    }

    private String sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
