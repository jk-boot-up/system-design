package com.jkbootup.crawler.core;

import java.util.LinkedHashSet;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/** Pulls the title and the followable links out of an HTML page. Links are normalised; rel=nofollow and a robots meta of nofollow are honoured. */
public final class LinkExtractor {
    public record Page(String title, Set<String> links) {}

    private LinkExtractor() {}

    public static Page extract(String pageUrl, String html) {
        Document doc = Jsoup.parse(html, pageUrl);
        String title = doc.title().strip();
        if (title.length() > 200) title = title.substring(0, 200);
        Element robotsMeta = doc.selectFirst("meta[name=robots]");
        if (robotsMeta != null && robotsMeta.attr("content").toLowerCase().contains("nofollow")) return new Page(title, Set.of());
        String base = doc.baseUri();
        Set<String> links = new LinkedHashSet<>();
        for (Element a : doc.select("a[href]")) {
            if (a.attr("rel").toLowerCase().contains("nofollow")) continue;
            UrlNormalizer.normalize(base, a.attr("href")).ifPresent(links::add);
        }
        return new Page(title, links);
    }
}
