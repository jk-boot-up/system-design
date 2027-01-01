package com.jkbootup.ids.core;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Turns an identifier into a code for people and links that shows neither time nor volume, and back.
 *
 * <p>An eight-round Feistel network over the 64 bits, with HMAC-SHA-256 as round function. Such a network is a permutation: different identifiers always
 * give different codes, so no table and no uniqueness check is needed. The code hides; it does not authorise. Whoever holds a code can still pass it on.
 *
 * <p>The code begins with a letter that names the key, so a new key can be brought in while old links keep working.
 */
public final class PublicCode {
    /** Crockford's alphabet: no I, L, O or U, so a code can be read out loud. */
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final int ROUNDS = 8;
    private static final int LENGTH = 13;                    // 13 x 5 bits hold 64 bits; the top bit is always zero

    private final Map<Character, Mac> keys = new TreeMap<>();
    private final char current;

    /** @param secrets key letter to secret; codes are made with the alphabetically last letter */
    public PublicCode(Map<Character, byte[]> secrets) {
        if (secrets.isEmpty()) throw new IllegalArgumentException("at least one key is needed");
        for (var e : secrets.entrySet()) {
            if (e.getKey() < 'A' || e.getKey() > 'Z') throw new IllegalArgumentException("a key letter is A to Z");
            if (e.getValue().length < 32) throw new IllegalArgumentException("a key has at least 32 bytes");
            try {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(e.getValue(), "HmacSHA256"));
                keys.put(e.getKey(), mac);
            } catch (GeneralSecurityException x) {
                throw new IllegalStateException(x);
            }
        }
        current = ((TreeMap<Character, Mac>) keys).lastKey();
    }

    public String encode(long id) {
        Mac mac = copy(keys.get(current));
        int left = (int) (id >>> 32), right = (int) id;
        for (int r = 0; r < ROUNDS; r++) {
            int t = left ^ round(mac, r, right);
            left = right;
            right = t;
        }
        long v = (long) left << 32 | right & 0xFFFFFFFFL;
        char[] out = new char[LENGTH + 1];
        out[0] = current;
        for (int i = LENGTH; i > 0; i--) {
            out[i] = ALPHABET.charAt((int) (v & 31));
            v >>>= 5;
        }
        return new String(out);
    }

    /** @throws IllegalArgumentException if the text cannot be a code; a typing mistake inside a well-formed code is not noticed */
    public long decode(String code) {
        if (code == null || code.length() != LENGTH + 1) throw new IllegalArgumentException("a code has " + (LENGTH + 1) + " characters");
        String text = code.toUpperCase(java.util.Locale.ROOT);
        Mac key = keys.get(text.charAt(0));
        if (key == null) throw new IllegalArgumentException("unknown key letter");
        long v = 0;
        for (int i = 1; i <= LENGTH; i++) {
            int digit = ALPHABET.indexOf(switch (text.charAt(i)) { case 'O' -> '0'; case 'I', 'L' -> '1'; default -> text.charAt(i); });
            if (digit < 0) throw new IllegalArgumentException("not a code character: " + text.charAt(i));
            if (i == 1 && digit > 15) throw new IllegalArgumentException("the code is too large");
            v = v << 5 | digit;
        }
        Mac mac = copy(key);
        int left = (int) (v >>> 32), right = (int) v;
        for (int r = ROUNDS - 1; r >= 0; r--) {
            int t = right ^ round(mac, r, left);
            right = left;
            left = t;
        }
        return (long) left << 32 | right & 0xFFFFFFFFL;
    }

    private static int round(Mac mac, int round, int half) {
        mac.update((byte) round);
        return ByteBuffer.wrap(mac.doFinal(ByteBuffer.allocate(4).putInt(half).array())).getInt();
    }

    /** A Mac is not safe for several threads; a copy carries the prepared key and is cheap. */
    private static Mac copy(Mac prototype) {
        try {
            return (Mac) prototype.clone();
        } catch (CloneNotSupportedException e) {
            throw new IllegalStateException(e);
        }
    }
}
