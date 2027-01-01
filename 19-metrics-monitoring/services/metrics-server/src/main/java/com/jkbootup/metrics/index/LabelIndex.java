package com.jkbootup.metrics.index;

import com.jkbootup.metrics.model.Matcher;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * For every label name and value, the sorted numbers of the series that carry it. The head keeps it in memory and grows it
 * ({@link MemIndex}); a block reads it from its file. Selecting is the same for both, so it lives here.
 */
public interface LabelIndex {
    Collection<String> labelNames();

    Collection<String> labelValues(String name);

    /** Sorted series numbers; empty when nothing carries the pair. */
    int[] postings(String name, String value);

    int[] all();

    /**
     * The series that satisfy every matcher. Matchers that accept an empty value ({@code env!="prod"}, {@code env=~".*"}) also
     * accept series without that label, so they are answered by subtraction: everything, minus the series with a refused value.
     */
    default int[] select(Collection<Matcher> matchers) {
        List<int[]> keep = new ArrayList<>(), remove = new ArrayList<>();
        for (Matcher m : matchers) {
            if (m.matches("")) {
                List<int[]> refused = new ArrayList<>();
                for (String v : labelValues(m.name())) if (!m.matches(v)) refused.add(postings(m.name(), v));
                remove.add(Postings.union(refused));
            } else if (m.op() == Matcher.Op.EQ) {
                int[] l = postings(m.name(), m.value());
                if (l.length == 0) return Postings.NONE;
                keep.add(l);
            } else {
                List<int[]> accepted = new ArrayList<>();
                for (String v : labelValues(m.name())) if (m.matches(v)) accepted.add(postings(m.name(), v));
                keep.add(Postings.union(accepted));
            }
        }
        if (keep.isEmpty()) keep.add(all());
        keep.sort((a, b) -> Integer.compare(a.length, b.length));    // the shortest list limits all later work
        int[] out = keep.getFirst();
        for (int i = 1; i < keep.size() && out.length > 0; i++) out = Postings.intersect(out, keep.get(i));
        for (int[] r : remove) out = Postings.subtract(out, r);
        return out;
    }
}
