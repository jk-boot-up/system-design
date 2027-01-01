package com.jkbootup.metrics.model;

/**
 * A special not-a-number that means "this series ended here". Written when a target or one of its series disappears, so a graph
 * stops at once instead of repeating the last value for the whole look-back window. It is one exact bit pattern, because an
 * application may report an ordinary NaN and that must stay an ordinary value.
 */
public final class Stale {
    public static final long BITS = 0x7ff0_0000_0000_0002L;
    public static final double VALUE = Double.longBitsToDouble(BITS);

    private Stale() {
    }

    public static boolean is(double v) {
        return Double.doubleToRawLongBits(v) == BITS;
    }
}
