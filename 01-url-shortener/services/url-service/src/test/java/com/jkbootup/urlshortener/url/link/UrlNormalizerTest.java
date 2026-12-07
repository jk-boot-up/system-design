package com.jkbootup.urlshortener.url.link;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UrlNormalizerTest {
    private final UrlNormalizer n = new UrlNormalizer(Set.of("sho.rt"));

    @Test
    void lowercasesSchemeAndHostAndDropsTheFragment() {
        assertEquals("https://example.com/Path?q=1", n.normalize("HTTPS://Example.COM/Path?q=1#top"));
    }

    @Test
    void addsRootPathAndKeepsPort() {
        assertEquals("http://example.com:8080/", n.normalize("http://example.com:8080"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "ftp://example.com/x", "javascript:alert(1)", "example.com", "https://user:pw@example.com/", "https:///nohost"})
    void rejectsInvalidUrls(String raw) {
        assertThrows(InvalidUrlException.class, () -> n.normalize(raw));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost/x", "http://127.0.0.1/", "http://10.1.2.3/", "http://192.168.0.5/", "http://169.254.169.254/latest",
            "http://[::1]/", "http://printer.local/", "https://sho.rt/abc"})
    void refusesPrivateAndOwnTargets(String raw) {
        assertThrows(TargetRefusedException.class, () -> n.normalize(raw));
    }

    @Test
    void rejectsOverlongUrls() {
        assertThrows(InvalidUrlException.class, () -> n.normalize("https://example.com/" + "a".repeat(2048)));
    }
}
