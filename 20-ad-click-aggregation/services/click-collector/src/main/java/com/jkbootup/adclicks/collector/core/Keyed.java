package com.jkbootup.adclicks.collector.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** HMAC-SHA-256 with a fixed key. Setting up a key costs more than hashing a short text, so one prepared instance is copied for each use. */
public final class Keyed {
    private final Mac prepared;

    public Keyed(String secret) {
        try {
            prepared = Mac.getInstance("HmacSHA256");
            prepared.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    byte[] of(byte[] text) {
        try {
            return ((Mac) prepared.clone()).doFinal(text);
        } catch (CloneNotSupportedException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A pseudonym of 16 hex digits. A plain hash of an address could be undone by hashing all four billion of them; without the key that
     * does not work.
     */
    public String pseudonym(String text) {
        return HexFormat.of().formatHex(of(text.getBytes(StandardCharsets.UTF_8)), 0, 8);
    }
}
