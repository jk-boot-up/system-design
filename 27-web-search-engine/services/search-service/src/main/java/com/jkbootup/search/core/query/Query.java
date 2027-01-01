package com.jkbootup.search.core.query;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A query after analysis.
 *
 * @param should  words that add to the score but may be missing
 * @param must    words that have to be there
 * @param phrases word sequences that have to be there in this order; their words are also in {@code must}
 * @param not     words that must not be there
 * @param site    only pages of this site, or null
 */
public record Query(List<String> should, List<String> must, List<List<String>> phrases, List<String> not, String site) {

    /** Every word that is scored, once each. */
    public Set<String> scored() {
        Set<String> all = new LinkedHashSet<>(must);
        all.addAll(should);
        return all;
    }

    public boolean isEmpty() { return should.isEmpty() && must.isEmpty(); }

    /** The same query, but no plain word is required any more. Phrases, exclusions and the site stay as they are. */
    public Query relaxed() {
        Set<String> kept = new LinkedHashSet<>();
        phrases.forEach(kept::addAll);
        Set<String> loose = new LinkedHashSet<>(should);
        for (String m : must) if (!kept.contains(m)) loose.add(m);
        return new Query(List.copyOf(loose), List.copyOf(kept), phrases, not, site);
    }

    /** The same query with one word exchanged, used for "did you mean". */
    public Query replace(String from, String to) {
        java.util.function.UnaryOperator<List<String>> swap = l -> l.stream().map(t -> t.equals(from) ? to : t).distinct().toList();
        return new Query(swap.apply(should), swap.apply(must),
                phrases.stream().map(p -> p.stream().map(t -> t.equals(from) ? to : t).toList()).toList(), not, site);
    }

    /** One spelling for all queries that mean the same, so that they share a cache entry. The order of words does not matter; in a phrase it does. */
    public String canonical() {
        return "s=" + should.stream().sorted().toList() + " m=" + must.stream().sorted().toList() + " p=" + phrases.stream().map(List::toString).sorted().toList()
                + " n=" + not.stream().sorted().toList() + " @" + site;
    }
}
