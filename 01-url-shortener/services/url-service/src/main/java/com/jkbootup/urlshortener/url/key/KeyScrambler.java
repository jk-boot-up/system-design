package com.jkbootup.urlshortener.url.key;

import java.math.BigInteger;

/**
 * Bijection on [0, 62^7): key = (id * MULTIPLIER + OFFSET) mod 62^7. The multiplier is coprime to 62^7, so the map is
 * one-to-one: different ids never give the same key, and consecutive ids give unrelated-looking keys (ADR 0002).
 */
public final class KeyScrambler {
    public static final int KEY_LENGTH = 7;
    public static final long KEY_SPACE = 3_521_614_606_208L; // 62^7
    static final long MULTIPLIER = 1_999_999_973L;            // odd, not a multiple of 31
    static final long OFFSET = 1_234_567_891L;

    private static final BigInteger SPACE = BigInteger.valueOf(KEY_SPACE);
    private static final BigInteger MUL = BigInteger.valueOf(MULTIPLIER);
    private static final BigInteger INVERSE = MUL.modInverse(SPACE);

    public String keyFor(long id) {
        if (id < 0 || id >= KEY_SPACE) throw new IllegalArgumentException("id outside the key space: " + id);
        long scrambled = BigInteger.valueOf(id).multiply(MUL).add(BigInteger.valueOf(OFFSET)).mod(SPACE).longValueExact();
        return Base62.encode(scrambled, KEY_LENGTH);
    }

    /** Inverse of {@link #keyFor}; used to tell whether a custom alias could collide with a generated key. */
    public long idFor(String key) {
        if (key.length() != KEY_LENGTH) throw new IllegalArgumentException("not a generated-length key");
        BigInteger scrambled = BigInteger.valueOf(Base62.decode(key));
        return scrambled.subtract(BigInteger.valueOf(OFFSET)).multiply(INVERSE).mod(SPACE).longValueExact();
    }
}
