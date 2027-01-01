package com.jkbootup.editor.core;

import java.util.SplittableRandom;

/**
 * The blocks in document order, as a treap (a search tree kept balanced by random priorities). Each node knows how many visible characters are
 * below it, so "which character is at index i" and "what is the index of this character" both take a logarithmic number of steps.
 */
final class BlockTree {
    private final SplittableRandom random;
    private Block root;
    private int size;

    BlockTree(long seed) {
        random = new SplittableRandom(seed);
    }

    int size() {
        return size;
    }

    int visible() {
        return root == null ? 0 : root.visibleBelow;
    }

    void addFirst(Block b) {
        prepare(b);
        if (root == null) root = b;
        else attachLeft(leftmost(root), b);
        settle(b);
    }

    void insertAfter(Block place, Block b) {
        prepare(b);
        if (place.treeRight == null) {
            place.treeRight = b;
            b.treeParent = place;
        } else {
            attachLeft(leftmost(place.treeRight), b);
        }
        settle(b);
    }

    void insertBefore(Block place, Block b) {
        prepare(b);
        if (place.treeLeft == null) {
            attachLeft(place, b);
        } else {
            Block last = rightmost(place.treeLeft);
            last.treeRight = b;
            b.treeParent = last;
        }
        settle(b);
    }

    void remove(Block b) {
        while (b.treeLeft != null || b.treeRight != null) {
            Block up = b.treeLeft == null ? b.treeRight
                    : b.treeRight == null || b.treeLeft.priority > b.treeRight.priority ? b.treeLeft : b.treeRight;
            rotateUp(up);
        }
        Block parent = b.treeParent;
        if (parent == null) root = null;
        else if (parent.treeLeft == b) parent.treeLeft = null;
        else parent.treeRight = null;
        b.treeParent = null;
        size--;
        for (Block p = parent; p != null; p = p.treeParent) recount(p);
    }

    /** Call after the visible length of a block changed. */
    void changed(Block b) {
        for (Block p = b; p != null; p = p.treeParent) recount(p);
    }

    /** The block that holds the visible character at {@code index}. */
    Block find(int index) {
        if (index < 0 || index >= visible()) throw new IndexOutOfBoundsException("index " + index + " of " + visible());
        Block b = root;
        int rest = index;
        while (true) {
            int left = count(b.treeLeft);
            if (rest < left) {
                b = b.treeLeft;
            } else if (rest < left + b.visible()) {
                return b;
            } else {
                rest -= left + b.visible();
                b = b.treeRight;
            }
        }
    }

    /** How many visible characters stand before this block. */
    int visibleBefore(Block b) {
        int n = count(b.treeLeft);
        for (Block c = b, p = b.treeParent; p != null; c = p, p = p.treeParent) {
            if (p.treeRight == c) n += count(p.treeLeft) + p.visible();
        }
        return n;
    }

    Block first() {
        return root == null ? null : leftmost(root);
    }

    Block next(Block b) {
        if (b.treeRight != null) return leftmost(b.treeRight);
        Block c = b;
        while (c.treeParent != null && c.treeParent.treeRight == c) c = c.treeParent;
        return c.treeParent;
    }

    private void prepare(Block b) {
        b.treeLeft = b.treeRight = b.treeParent = null;
        b.priority = random.nextInt();
        b.visibleBelow = b.visible();
        size++;
    }

    private static void attachLeft(Block parent, Block b) {
        parent.treeLeft = b;
        b.treeParent = parent;
    }

    private void settle(Block b) {
        for (Block p = b.treeParent; p != null; p = p.treeParent) recount(p);
        while (b.treeParent != null && b.priority > b.treeParent.priority) rotateUp(b);
    }

    private void rotateUp(Block b) {
        Block p = b.treeParent;
        Block g = p.treeParent;
        if (p.treeLeft == b) {
            p.treeLeft = b.treeRight;
            if (b.treeRight != null) b.treeRight.treeParent = p;
            b.treeRight = p;
        } else {
            p.treeRight = b.treeLeft;
            if (b.treeLeft != null) b.treeLeft.treeParent = p;
            b.treeLeft = p;
        }
        p.treeParent = b;
        b.treeParent = g;
        if (g == null) root = b;
        else if (g.treeLeft == p) g.treeLeft = b;
        else g.treeRight = b;
        recount(p);
        recount(b);
    }

    private static void recount(Block b) {
        b.visibleBelow = count(b.treeLeft) + b.visible() + count(b.treeRight);
    }

    private static int count(Block b) {
        return b == null ? 0 : b.visibleBelow;
    }

    private static Block leftmost(Block b) {
        while (b.treeLeft != null) b = b.treeLeft;
        return b;
    }

    private static Block rightmost(Block b) {
        while (b.treeRight != null) b = b.treeRight;
        return b;
    }
}
