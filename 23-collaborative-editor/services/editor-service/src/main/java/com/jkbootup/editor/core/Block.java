package com.jkbootup.editor.core;

import java.util.ArrayList;
import java.util.List;

/**
 * A run of characters that were typed one after another by one site. One object for the run instead of one per character is what makes the
 * structure affordable: people type words, not single letters at random places.
 *
 * <p>Inside a block every character is the only right child of the one before it. So children can hang only on the ends: left children on the
 * first character, right children on the last. A child that arrives for a character in the middle splits the block there.
 */
final class Block {
    final int site;
    final int start;
    final Id parent;
    final Side side;
    int length;
    /** Null once deleted: a tombstone keeps its place in the tree but not its text. */
    StringBuilder text;
    List<Block> leftChildren = List.of();
    List<Block> rightChildren = List.of();

    // links of the balanced tree that holds the document order
    Block treeLeft;
    Block treeRight;
    Block treeParent;
    int priority;
    int visibleBelow;

    Block(int site, int start, int length, Id parent, Side side, StringBuilder text) {
        this.site = site;
        this.start = start;
        this.length = length;
        this.parent = parent;
        this.side = side;
        this.text = text;
    }

    int end() {
        return start + length;
    }

    boolean deleted() {
        return text == null;
    }

    int visible() {
        return text == null ? 0 : length;
    }

    Id firstId() {
        return new Id(site, start);
    }

    Id lastId() {
        return new Id(site, end() - 1);
    }

    /** Adds a child among its siblings in the order of names and returns its place. */
    int addChild(Block child) {
        List<Block> siblings = child.side == Side.LEFT ? leftChildren : rightChildren;
        if (siblings.isEmpty()) {
            siblings = new ArrayList<>(1);
            if (child.side == Side.LEFT) leftChildren = siblings; else rightChildren = siblings;
        }
        int i = siblings.size();
        while (i > 0 && siblings.get(i - 1).firstId().compareTo(child.firstId()) > 0) i--;
        siblings.add(i, child);
        return i;
    }
}
