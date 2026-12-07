package com.jkbootup.crawler.core;

import java.net.IDN;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Turns every spelling of a URL into one canonical string so that deduplication works: lower-case scheme and host, default ports
 * dropped, fragment removed, dot segments resolved, query parameters sorted, tracking parameters removed. Only http and https are
 * crawled; anything else (mailto:, javascript:, ftp:) yields empty.
 */
public final class UrlNormalizer {
    private static final Set<String> TRACKING = Set.of("utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "gclid", "fbclid", "ref");
    private static final int MAX_LENGTH = 2048;

    private UrlNormalizer() {}

    public static Optional<String> normalize(String base, String link) {
        try {
            if (link == null || link.isBlank()) return Optional.empty();
            String text = asciiHost(link.strip());
            URI uri = (base == null ? new URI(text) : new URI(base).resolve(text)).normalize();
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) return Optional.empty();
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return Optional.empty();
            host = IDN.toASCII(host.toLowerCase(Locale.ROOT));
            int port = uri.getPort();
            if ((scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443)) port = -1;
            String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
            StringBuilder sb = new StringBuilder(scheme).append("://").append(host);
            if (port != -1) sb.append(':').append(port);
            sb.append(path);
            String query = cleanQuery(uri.getRawQuery());
            if (!query.isEmpty()) sb.append('?').append(query);
            return sb.length() > MAX_LENGTH ? Optional.empty() : Optional.of(sb.toString());
        } catch (URISyntaxException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public static Optional<String> normalize(String url) {
        return normalize(null, url);
    }

    public static String host(String normalizedUrl) {
        URI u = URI.create(normalizedUrl);
        return u.getPort() == -1 ? u.getHost() : u.getHost() + ":" + u.getPort();
    }

    /** java.net.URI cannot parse a non-ASCII host, so convert it to punycode first. */
    private static String asciiHost(String link) {
        int s = link.indexOf("//");
        if (s < 0 || link.chars().allMatch(c -> c < 128)) return link;
        int e = s + 2;
        while (e < link.length() && "/?#".indexOf(link.charAt(e)) < 0) e++;
        String authority = link.substring(s + 2, e);
        int at = authority.lastIndexOf('@');
        String hostPort = authority.substring(at + 1);
        int colon = hostPort.lastIndexOf(':');
        String host = colon > 0 ? hostPort.substring(0, colon) : hostPort;
        String rest = colon > 0 ? hostPort.substring(colon) : "";
        return link.substring(0, s + 2) + authority.substring(0, at + 1) + IDN.toASCII(host) + rest + link.substring(e);
    }

    private static String cleanQuery(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        TreeMap<String, String> sorted = new TreeMap<>();
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) continue;
            String name = pair.contains("=") ? pair.substring(0, pair.indexOf('=')) : pair;
            if (TRACKING.contains(name.toLowerCase(Locale.ROOT))) continue;
            sorted.merge(name, pair, (a, b) -> a + "&" + b);
        }
        return String.join("&", sorted.values());
    }
}
