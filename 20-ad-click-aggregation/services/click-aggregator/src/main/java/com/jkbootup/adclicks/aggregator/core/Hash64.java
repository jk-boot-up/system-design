package com.jkbootup.adclicks.aggregator.core;

/**
 * A 64-bit hash of a string: FNV-1a over the characters, then a finalizer that spreads the entropy to all bits (FNV alone leaves the low bits
 * weak for short strings). The collector has the same function; both test it against the same fixed values, because the two must agree on
 * the partition of an ad.
 */
public final class Hash64 {
    private Hash64() {}

    public static long of(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) h = (h ^ s.charAt(i)) * 0x100000001b3L;
        return mix(h);
    }

    public static long mix(long h) {
        h = (h ^ (h >>> 33)) * 0xff51afd7ed558ccdL;
        h = (h ^ (h >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return h ^ (h >>> 33);
    }
}
