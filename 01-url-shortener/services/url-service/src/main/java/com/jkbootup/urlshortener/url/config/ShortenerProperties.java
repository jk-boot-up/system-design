package com.jkbootup.urlshortener.url.config;

import java.net.URI;
import java.util.HashSet;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code baseUrl}: public origin of the redirect service. {@code ownHosts}: extra hosts that must never be shortened. */
@ConfigurationProperties("shortener")
public record ShortenerProperties(String baseUrl, int keyBlockSize, Set<String> ownHosts) {
    public ShortenerProperties {
        baseUrl = baseUrl.replaceAll("/+$", "");
        Set<String> hosts = new HashSet<>(ownHosts == null ? Set.of() : ownHosts);
        hosts.add(URI.create(baseUrl).getHost().toLowerCase());
        ownHosts = Set.copyOf(hosts);
    }
}
