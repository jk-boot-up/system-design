package com.jkbootup.editor.core;

/**
 * The name of one character for ever: the site that typed it and that site's counter at the time. Positions move when others type; names do not,
 * and that is the whole reason a merge needs no central referee.
 */
public record Id(int site, int counter) implements Comparable<Id> {

    /** An invisible character before the document. Real sites start at 1. */
    public static final Id ROOT = new Id(0, 0);

    /** Any total order works, as long as every replica uses the same one. */
    @Override
    public int compareTo(Id other) {
        int bySite = Integer.compare(site, other.site);
        return bySite != 0 ? bySite : Integer.compare(counter, other.counter);
    }

    @Override
    public String toString() {
        return site + ":" + counter;
    }
}
