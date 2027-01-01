package com.jkbootup.payment.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Hashes. {@link #of} describes what a request asks for, so that a key used again for a different wish is caught instead of answered with the wrong payment. */
public final class Fingerprint {
    private Fingerprint() {}

    public static byte[] of(Object... parts) {
        StringBuilder b = new StringBuilder();
        // The length goes first: ("ab","c") and ("a","bc") must not look the same.
        for (Object p : parts) { String s = String.valueOf(p); b.append(s.length()).append(':').append(s).append(';'); }
        return sha256(b.toString());
    }

    public static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
