package com.jkbootup.objects.core;

/**
 * Arithmetic on bytes in which every division works out: the field with 256 elements. Adding is XOR. Multiplying is the product of two polynomials
 * modulo x^8 + x^4 + x^3 + x^2 + 1 (0x11D). Ordinary integers would not do: products outgrow a byte, and most divisions leave a remainder.
 */
public final class GaloisField {
    private static final int POLYNOMIAL = 0x11D;
    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];
    /** PRODUCT[a][b] = a times b. 64 KiB; one row is 256 bytes, so the row in use stays in the fastest cache of the processor. */
    private static final byte[][] PRODUCT = new byte[256][256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {             // 2 generates the whole field: its powers visit every element except zero
            EXP[i] = EXP[i + 255] = x;
            LOG[x] = i;
            x <<= 1;
            if (x > 255) x ^= POLYNOMIAL;
        }
        for (int a = 1; a < 256; a++) for (int b = 1; b < 256; b++) PRODUCT[a][b] = (byte) EXP[LOG[a] + LOG[b]];
    }

    private GaloisField() {}

    public static int multiply(int a, int b) { return PRODUCT[a][b] & 0xff; }

    public static int inverse(int a) {
        if (a == 0) throw new ArithmeticException("zero has no inverse");
        return EXP[255 - LOG[a]];
    }

    public static int power(int a, int n) {
        if (n == 0) return 1;
        return a == 0 ? 0 : EXP[LOG[a] * n % 255];
    }

    /** out[i] += factor * in[i] for a whole range: the only loop in which an encoder spends time. */
    static void multiplyAdd(int factor, byte[] in, int inAt, byte[] out, int outAt, int length) {
        if (factor == 0) return;
        if (factor == 1) {                          // plain XOR, which the compiler turns into vector instructions
            for (int i = 0; i < length; i++) out[outAt + i] ^= in[inAt + i];
            return;
        }
        byte[] row = PRODUCT[factor];
        for (int i = 0; i < length; i++) out[outAt + i] ^= row[in[inAt + i] & 0xff];
    }
}
