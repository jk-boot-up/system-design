package com.jkbootup.proximity.geo;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Points in the order of a 64-bit key, which is how a database keeps them in a B-tree. Both the geohash index and the cell index use it, so a
 * difference between the two comes from the shape of their cells and from nothing else.
 *
 * <p>The structure is a B-tree with two levels: a list of blocks, each a sorted array of at most 512 keys. A range scan reads neighbouring
 * array slots, which the processor's cache likes; a red-black tree would jump to a new place in memory for every point. Keys may repeat: a
 * shopping centre has many shops at one position. Not safe for concurrent writes; the caller holds a lock.
 */
final class SortedPoints {
    static final int BLOCK = 512;

    private static final class Block {
        final long[] keys = new long[BLOCK];
        final Point[] points = new Point[BLOCK];
        int size;
    }

    private final List<Block> blocks = new ArrayList<>(List.of(new Block()));
    private int size;

    int size() { return size; }

    void add(long key, Point p) {
        int b = Math.max(0, firstBlockEndingAtOrAfter(key));
        if (b == blocks.size()) b--;                                       // larger than every key: goes into the last block
        Block block = blocks.get(b);
        if (block.size == BLOCK) {
            Block right = split(block);
            blocks.add(b + 1, right);
            if (key > block.keys[block.size - 1]) block = right;
        }
        int at = lowerBound(block, key);
        System.arraycopy(block.keys, at, block.keys, at + 1, block.size - at);
        System.arraycopy(block.points, at, block.points, at + 1, block.size - at);
        block.keys[at] = key;
        block.points[at] = p;
        block.size++;
        size++;
    }

    boolean remove(long key, long id) {
        for (int b = firstBlockEndingAtOrAfter(key); b < blocks.size(); b++) {
            Block block = blocks.get(b);
            for (int i = lowerBound(block, key); i < block.size; i++) {
                if (block.keys[i] != key) return false;
                if (block.points[i].id() != id) continue;
                System.arraycopy(block.keys, i + 1, block.keys, i, block.size - i - 1);
                System.arraycopy(block.points, i + 1, block.points, i, block.size - i - 1);
                block.points[--block.size] = null;                        // let the collector have it
                size--;
                if (block.size == 0 && blocks.size() > 1) blocks.remove(b);
                return true;
            }
        }
        return false;
    }

    /** Offers every point with {@code from <= key <= to}. */
    void range(long from, long to, Consumer<Point> sink) {
        for (int b = firstBlockEndingAtOrAfter(from); b < blocks.size(); b++) {
            Block block = blocks.get(b);
            for (int i = lowerBound(block, from); i < block.size; i++) {
                if (block.keys[i] > to) return;
                sink.accept(block.points[i]);
            }
        }
    }

    private static Block split(Block left) {
        Block right = new Block();
        int half = BLOCK / 2;
        right.size = BLOCK - half;
        System.arraycopy(left.keys, half, right.keys, 0, right.size);
        System.arraycopy(left.points, half, right.points, 0, right.size);
        java.util.Arrays.fill(left.points, half, BLOCK, null);
        left.size = half;
        return right;
    }

    /** Index of the first block whose last key is not smaller than {@code key}; the number of blocks when there is none. */
    private int firstBlockEndingAtOrAfter(long key) {
        int lo = 0, hi = blocks.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            Block b = blocks.get(mid);
            if (b.size == 0 || b.keys[b.size - 1] < key) lo = mid + 1; else hi = mid;
        }
        return lo;
    }

    /** First slot whose key is not smaller than {@code key}. */
    private static int lowerBound(Block b, long key) {
        int lo = 0, hi = b.size;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (b.keys[mid] < key) lo = mid + 1; else hi = mid;
        }
        return lo;
    }
}
