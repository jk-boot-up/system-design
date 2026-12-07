package com.jkbootup.urlshortener.url.key;

/** Base62 encoding of non-negative numbers, fixed width so every generated key has the same length. */
public final class Base62 {
    static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    private Base62() {}

    public static String encode(long value, int width) {
        if (value < 0) throw new IllegalArgumentException("value must not be negative");
        char[] out = new char[width];
        for (int i = width - 1; i >= 0; i--) {
            out[i] = ALPHABET.charAt((int) (value % 62));
            value /= 62;
        }
        if (value != 0) throw new IllegalArgumentException("value does not fit in " + width + " characters");
        return new String(out);
    }

    public static long decode(String text) {
        long value = 0;
        for (int i = 0; i < text.length(); i++) {
            int digit = ALPHABET.indexOf(text.charAt(i));
            if (digit < 0) throw new IllegalArgumentException("not a Base62 character: " + text.charAt(i));
            value = Math.addExact(Math.multiplyExact(value, 62L), digit);
        }
        return value;
    }
}
