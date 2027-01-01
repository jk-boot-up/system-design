package com.jkbootup.editor.core;

import java.util.List;

/** One edit in terms of names, never of positions. Each operation uses up counters of its site, so a counter says exactly what has been seen. */
public sealed interface Op {

    int counter();

    /** How many counters this operation uses up. */
    int span();

    default int next() {
        return counter() + span();
    }

    /**
     * Text typed in one go. Its characters get the counters {@code counter, counter + 1, …}; the first hangs on {@code parent}, and each of the
     * others is the right child of the one before it.
     */
    record Insert(int counter, Id parent, Side side, String text) implements Op {
        @Override
        public int span() {
            return text.length();
        }
    }

    /** Marks characters as deleted. Deleting twice is the same as deleting once. */
    record Delete(int counter, List<Range> ranges) implements Op {
        public Delete {
            ranges = List.copyOf(ranges);
        }

        @Override
        public int span() {
            return 1;
        }
    }

    /** {@code length} characters of one site, starting at {@code start}. */
    record Range(int site, int start, int length) {
        public int end() {
            return start + length;
        }
    }
}
