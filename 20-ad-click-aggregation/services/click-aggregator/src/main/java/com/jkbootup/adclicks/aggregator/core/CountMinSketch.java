package com.jkbootup.adclicks.aggregator.core;

/**
 * Counts very many different keys in a fixed amount of memory. It never counts too low. With width w and depth d, and N as the sum of all
 * counts, the estimate is too high by more than e/w * N only with a chance of e^-d.
 *
 * <p>This one updates conservatively: only the counters that hold the minimum are raised. The error becomes several times smaller for the
 * same memory. The price is that two such sketches cannot be added together; here each partition keeps its own, so that is not needed.
 */
public final class CountMinSketch {
    private final int width, depth;
    private final int[] cells;
    private long total;

    public CountMinSketch(int width, int depth) {
        this.width = width;
        this.depth = depth;
        this.cells = new int[width * depth];
    }

    /** The smallest sketch that is wrong by more than {@code epsilon * N} with a chance of at most {@code delta}. */
    public static CountMinSketch forError(double epsilon, double delta) {
        return new CountMinSketch((int) Math.ceil(Math.E / epsilon), (int) Math.ceil(Math.log(1 / delta)));
    }

    /** Adds one and returns the new estimate. */
    public int add(long hash) {
        total++;
        int next = estimate(hash) + 1;
        for (int row = 0; row < depth; row++) {
            int cell = cell(hash, row);
            if (cells[cell] < next) cells[cell] = next;
        }
        return next;
    }

    public int estimate(long hash) {
        int min = Integer.MAX_VALUE;
        for (int row = 0; row < depth; row++) min = Math.min(min, cells[cell(hash, row)]);
        return min;
    }

    /** Two halves of one good hash give as many row hashes as needed: h1 + row * h2. */
    private int cell(long hash, int row) {
        int h1 = (int) hash, h2 = (int) (hash >>> 32) | 1;
        return row * width + Integer.remainderUnsigned(h1 + row * h2, width);
    }

    public void clear() {
        java.util.Arrays.fill(cells, 0);
        total = 0;
    }

    public long total() {
        return total;
    }

    /** The most that an estimate is too high, except with a chance of e^-depth. */
    public double errorBound() {
        return Math.E / width * total;
    }

    public int bytes() {
        return cells.length * Integer.BYTES;
    }
}
