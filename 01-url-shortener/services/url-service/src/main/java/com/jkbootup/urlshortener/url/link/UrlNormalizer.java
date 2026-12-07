package com.jkbootup.urlshortener.url.link;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;

/** Validates and normalises a target URL: http(s) only, no credentials, no private or loopback host, no fragment. */
public final class UrlNormalizer {
    public static final int MAX_LENGTH = 2048;
    private final Set<String> ownHosts;

    public UrlNormalizer(Set<String> ownHosts) {
        this.ownHosts = Set.copyOf(ownHosts);
    }

    public String normalize(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_LENGTH) throw new InvalidUrlException("empty or too long");
        URI uri;
        try {
            uri = new URI(raw.strip());
        } catch (URISyntaxException e) {
            throw new InvalidUrlException("not a valid URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) throw new InvalidUrlException("only http and https are allowed");
        if (uri.getUserInfo() != null) throw new InvalidUrlException("credentials in the URL are not allowed");
        String host = uri.getHost();
        if (host == null || host.isBlank()) throw new InvalidUrlException("missing host");
        host = host.toLowerCase(Locale.ROOT);
        if (ownHosts.contains(host)) throw new TargetRefusedException("a short link cannot point to this service");
        if (isPrivate(host)) throw new TargetRefusedException("private and loopback addresses are refused");
        try {
            return new URI(scheme, null, host, uri.getPort(), uri.getRawPath().isEmpty() ? "/" : null, null, null)
                    .toString().replaceFirst("/$", "") + rebuild(uri);
        } catch (URISyntaxException e) {
            throw new InvalidUrlException("not a valid URL");
        }
    }

    private static String rebuild(URI uri) {
        String path = uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        return path + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
    }

    /** Literal IPs and well-known local names only; DNS-based checks belong in the redirect-time and fetch-time layers. */
    private static boolean isPrivate(String host) {
        if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) return true;
        boolean literal = host.matches("[0-9.]+") || host.startsWith("[");
        if (!literal) return false;
        try {
            InetAddress a = InetAddress.getByName(host.replaceAll("[\\[\\]]", ""));
            return a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                    || a.isMulticastAddress() || (a.getAddress().length == 16 && (a.getAddress()[0] & 0xfe) == 0xfc);
        } catch (Exception e) {
            return true;
        }
    }
}
