package com.jkbootup.pastebin;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code kvNodes}: base URLs of the key-value nodes; any of them can serve any request, so the client fails over between them. */
@ConfigurationProperties("paste")
public record PasteProperties(List<String> kvNodes, Duration kvTimeout, int maxBytes, Duration defaultTtl, Duration maxTtl, String baseUrl) {
    public PasteProperties {
        if (kvNodes == null || kvNodes.isEmpty()) throw new IllegalArgumentException("paste.kv-nodes is required");
        baseUrl = baseUrl.replaceAll("/+$", "");
    }
}
