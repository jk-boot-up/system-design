package com.jkbootup.adclicks.collector;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param tokenSecrets  the first one signs, all of them verify; so a secret can be changed without breaking ads that are already on a page
 * @param privacySecret key of the hash that replaces device ids and network addresses
 * @param partners      {@code name:key} of everyone who may call {@code POST /v1/clicks}
 * @param landingUrl    where a click leads; the id of the ad is added at the end (a stand-in for the catalogue of ads)
 * @param redirectWait  how long a person may wait for the log before the redirect is sent anyway
 */
@ConfigurationProperties("collector")
public record CollectorProperties(String bootstrap, int partitions, List<String> tokenSecrets, String privacySecret, List<String> partners,
                                  String landingUrl, boolean devImpressions, Duration redirectWait, Duration deliveryTimeout, Path spillDir) {
    public CollectorProperties {
        if (tokenSecrets == null || tokenSecrets.isEmpty() || tokenSecrets.stream().anyMatch(s -> s.length() < 32)) {
            throw new IllegalArgumentException("collector.token-secrets needs secrets of at least 32 characters");
        }
        if (privacySecret == null || privacySecret.length() < 32) throw new IllegalArgumentException("collector.privacy-secret needs at least 32 characters");
        if (partners == null) partners = List.of();
        if (partners.stream().anyMatch(p -> !p.matches("[a-z0-9-]+:.{16,}"))) {
            throw new IllegalArgumentException("collector.partners needs entries of the form name:key, with keys of at least 16 characters");
        }
    }
}
