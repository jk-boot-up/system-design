package com.jkbootup.objects.core;

import java.util.Arrays;

/**
 * Reed–Solomon erasure code: k data shards give m parity shards, and any k of the k + m bring everything back.
 *
 * <p>Row r of the generator matrix turns the k data bytes at one position into byte r of the output. The matrix starts as a Vandermonde matrix (row r
 * holds the powers of r), of which every choice of k rows can be inverted, and is then multiplied by the inverse of its own top square. That keeps the
 * property and makes the top square the identity: data shards are the data itself, so a healthy read needs no arithmetic at all.
 *
 * <p>With k = 1 every row is 1 and each "parity" shard is a plain copy. Replication is thus the smallest case of the same code, and the rest of the
 * system does not need a second path for it.
 */
public final class ReedSolomon {
    /** Work through the shards in pieces that stay in the processor's cache while all parity rows read them. */
    private static final int BLOCK = 8 << 10;

    public final int k;
    public final int m;
    private final int[][] matrix;       // (k + m) rows, k columns; the first k rows are the identity

    public ReedSolomon(int k, int m) {
        if (k < 1 || m < 0 || k + m > 255) throw new IllegalArgumentException("need 1 <= k and k + m <= 255");
        this.k = k;
        this.m = m;
        int[][] vandermonde = new int[k + m][k];
        for (int r = 0; r < k + m; r++) for (int c = 0; c < k; c++) vandermonde[r][c] = GaloisField.power(r, c);
        matrix = multiply(vandermonde, invert(Arrays.copyOf(vandermonde, k)));
    }

    public int total() { return k + m; }

    int[] row(int r) { return matrix[r].clone(); }

    /** Parity for data that lies in one array: shard i is data[i * shardLength, (i + 1) * shardLength). */
    public byte[][] encode(byte[] data, int shardLength) {
        byte[][] parity = new byte[m][shardLength];
        for (int at = 0; at < shardLength; at += BLOCK) {
            int n = Math.min(BLOCK, shardLength - at);
            for (int p = 0; p < m; p++) for (int d = 0; d < k; d++) GaloisField.multiplyAdd(matrix[k + p][d], data, d * shardLength + at, parity[p], at, n);
        }
        return parity;
    }

    /** Fills in every null entry of {@code shards}. At least k entries must be present. */
    public void reconstruct(byte[][] shards, int shardLength) {
        if (shards.length != total()) throw new IllegalArgumentException("expected " + total() + " places for shards");
        int[] have = new int[k];
        int n = 0;
        for (int i = 0; i < shards.length && n < k; i++) if (shards[i] != null) have[n++] = i;
        if (n < k) throw new IllegalStateException("only " + n + " shards left, " + k + " are needed");
        int[][] square = new int[k][];
        for (int i = 0; i < k; i++) square[i] = matrix[have[i]];
        int[][] inverse = null;
        for (int lost = 0; lost < shards.length; lost++) {
            if (shards[lost] != null) continue;
            if (inverse == null) inverse = invert(square);
            // data = inverse * present, and lost = matrix[lost] * data: joined into one row, so even a parity shard is rebuilt in one pass
            int[] row = multiply(new int[][] {matrix[lost]}, inverse)[0];
            byte[] out = new byte[shardLength];
            for (int at = 0; at < shardLength; at += BLOCK) {
                int len = Math.min(BLOCK, shardLength - at);
                for (int i = 0; i < k; i++) GaloisField.multiplyAdd(row[i], shards[have[i]], at, out, at, len);
            }
            shards[lost] = out;                 // not one of "have", so later rounds still use only what was really read
        }
    }

    private static int[][] multiply(int[][] a, int[][] b) {
        int[][] out = new int[a.length][b[0].length];
        for (int r = 0; r < a.length; r++) for (int c = 0; c < b[0].length; c++) for (int i = 0; i < b.length; i++) out[r][c] ^= GaloisField.multiply(a[r][i], b[i][c]);
        return out;
    }

    /** Gauss–Jordan elimination, in the field. */
    static int[][] invert(int[][] square) {
        int n = square.length;
        int[][] a = new int[n][2 * n];
        for (int r = 0; r < n; r++) {
            System.arraycopy(square[r], 0, a[r], 0, n);
            a[r][n + r] = 1;
        }
        for (int c = 0; c < n; c++) {
            int pivot = c;
            while (pivot < n && a[pivot][c] == 0) pivot++;
            if (pivot == n) throw new IllegalArgumentException("the matrix has no inverse");
            int[] swap = a[c]; a[c] = a[pivot]; a[pivot] = swap;
            int scale = GaloisField.inverse(a[c][c]);
            for (int j = 0; j < 2 * n; j++) a[c][j] = GaloisField.multiply(a[c][j], scale);
            for (int r = 0; r < n; r++) {
                int f = a[r][c];
                if (r == c || f == 0) continue;
                for (int j = 0; j < 2 * n; j++) a[r][j] ^= GaloisField.multiply(f, a[c][j]);
            }
        }
        int[][] out = new int[n][];
        for (int r = 0; r < n; r++) out[r] = Arrays.copyOfRange(a[r], n, 2 * n);
        return out;
    }
}
