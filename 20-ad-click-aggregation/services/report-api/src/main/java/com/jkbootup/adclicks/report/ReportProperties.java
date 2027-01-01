package com.jkbootup.adclicks.report;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param keys       {@code advertiser:key}; the advertiser {@code *} is an operator, who sees all ads
 * @param partitions how many partitions the raw log has; while one of them was never read, no minute is final
 */
@ConfigurationProperties("report")
public record ReportProperties(List<String> keys, int partitions) {
    public ReportProperties {
        if (keys == null || keys.isEmpty() || keys.stream().anyMatch(k -> !k.matches("([a-z0-9-]+|\\*):.{16,}"))) {
            throw new IllegalArgumentException("report.keys needs entries of the form advertiser:key, with keys of at least 16 characters");
        }
    }
}
