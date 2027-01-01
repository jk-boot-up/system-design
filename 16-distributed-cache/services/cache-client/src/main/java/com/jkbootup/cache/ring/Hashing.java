package com.jkbootup.cache.ring;

import java.nio.charset.StandardCharsets;

/**
 * The 64-bit hash that places keys and virtual nodes on the ring.
 *
 * <p>FNV-1a over the UTF-8 bytes is short and has no dependencies, but its high bits are weak for short, similar strings such as
 * {@code product:1}, {@code product:2}. The finalizer spreads every input bit over all 64 output bits; without it the ring gets lumps.
 * The function is part of the wire contract: change it and every client looks for its keys on the wrong node.
 */
public final class Hashing {
    private static final long OFFSET = 0xcbf29ce484222325L;
    private static final long PRIME = 0x100000001b3L;

    private Hashing() {
    }

    public static long hash64(String text) {
        long h = OFFSET;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x80) return hash64(text.getBytes(StandardCharsets.UTF_8));      // the quick path is only right for ASCII
            h = (h ^ c) * PRIME;
        }
        return mix(h);
    }

    private static long hash64(byte[] bytes) {
        long h = OFFSET;
        for (byte b : bytes) h = (h ^ (b & 0xff)) * PRIME;
        return mix(h);
    }

    /** Two rounds of xor-shift and multiply: a change of one input bit flips about half of the output bits. */
    public static long mix(long h) {
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        h *= 0xc4ceb9fe1a85ec53L;
        return h ^ (h >>> 33);
    }
}
