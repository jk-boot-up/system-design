package com.jkbootup.search.core.index;

import com.jkbootup.search.core.text.SimHash;
import java.net.URI;
import java.util.Locale;

/** A page as the index sees it. {@code pageId} is derived from the address, so every machine computes the same one without asking anybody. */
public record PageDoc(long pageId, String url, String site, String title, String body, long crawledAt) {

    public static PageDoc of(String url, String title, String body, long crawledAt) {
        return new PageDoc(pageId(url), url, siteOf(url), title, body, crawledAt);
    }

    /** 63 bits, never negative: easy to read in SQL and in JSON. */
    public static long pageId(String url) { return SimHash.hash(url) & Long.MAX_VALUE; }

    public static String siteOf(String url) {
        String host = URI.create(url).getHost();
        if (host == null) throw new IllegalArgumentException("no host in " + url);
        return host.toLowerCase(Locale.ROOT);
    }

    public static int shardOf(long pageId, int shards) { return (int) (pageId % shards); }
}
