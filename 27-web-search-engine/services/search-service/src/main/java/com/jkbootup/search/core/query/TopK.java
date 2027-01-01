package com.jkbootup.search.core.query;

import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;

/** Keeps the best {@code k} hits. The worst of them is the bar that a new page has to clear, and it only ever rises. */
final class TopK {
    private final int k;
    private final PriorityQueue<Hit> worstFirst;

    TopK(int k) { this.k = k; this.worstFirst = new PriorityQueue<>(k + 1, Hit.BEST_FIRST.reversed()); }

    double bar() { return worstFirst.size() < k ? Double.NEGATIVE_INFINITY : worstFirst.peek().score(); }

    void offer(Hit h) {
        if (worstFirst.size() < k) worstFirst.add(h);
        else if (Hit.BEST_FIRST.compare(h, worstFirst.peek()) < 0) { worstFirst.poll(); worstFirst.add(h); }
    }

    List<Hit> best() {
        List<Hit> out = new ArrayList<>(worstFirst);
        out.sort(Hit.BEST_FIRST);
        return out;
    }
}
