package com.jkbootup.metrics.scrape;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Targets that are scraped in the same way. An address is {@code host:port} or {@code host:port/path}; {@code {1..50}} in it stands for
 * fifty addresses, which is how the load test makes a fleet.
 *
 * @param sampleLimit a target that suddenly exposes more samples than this is refused as a whole, 0 for no limit
 */
public record TargetGroup(String job, List<String> addresses, Map<String, String> labels, long intervalMs, long timeoutMs, int sampleLimit) {
    private static final Pattern RANGE = Pattern.compile("\\{(\\d+)\\.\\.(\\d+)}");

    public TargetGroup {
        if (job == null || job.isBlank()) throw new IllegalArgumentException("a scrape group needs a job name");
        if (intervalMs <= 0 || timeoutMs <= 0 || timeoutMs > intervalMs)
            throw new IllegalArgumentException("job " + job + ": the timeout must be positive and not longer than the interval");
        addresses = addresses.stream().flatMap(a -> expand(a).stream()).toList();
        labels = labels == null ? Map.of() : Map.copyOf(labels);
    }

    static List<String> expand(String address) {
        Matcher m = RANGE.matcher(address);
        if (!m.find()) return List.of(address);
        List<String> out = new ArrayList<>();
        for (int i = Integer.parseInt(m.group(1)); i <= Integer.parseInt(m.group(2)); i++)
            out.add(address.substring(0, m.start()) + i + address.substring(m.end()));
        return out;
    }
}
