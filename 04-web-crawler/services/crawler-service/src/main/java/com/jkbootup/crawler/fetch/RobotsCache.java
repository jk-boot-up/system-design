package com.jkbootup.crawler.fetch;

import com.jkbootup.crawler.CrawlerProperties;
import com.jkbootup.crawler.core.RobotsRules;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** robots.txt per origin, cached. 2xx: parse; 4xx: no restrictions; 5xx or network failure: assume disallowed, and retry soon (RFC 9309 §2.3.1). */
@Component
public class RobotsCache {
    private record Entry(RobotsRules rules, Instant expires) {}

    private final ConcurrentHashMap<String, Entry> cache = new ConcurrentHashMap<>();
    private final Fetcher fetcher;
    private final CrawlerProperties props;
    private final Clock clock;

    public RobotsCache(Fetcher fetcher, CrawlerProperties props, Clock clock) {
        this.fetcher = fetcher;
        this.props = props;
        this.clock = clock;
    }

    public RobotsRules rulesFor(String origin) {
        Entry e = cache.get(origin);
        if (e != null && e.expires().isAfter(clock.instant())) return e.rules();
        var r = fetcher.fetchRobots(origin);
        RobotsRules rules;
        Duration ttl = props.robotsTtl();
        if (r.outcome() != Fetcher.Outcome.OK || r.status() >= 500) { rules = RobotsRules.disallowAll(); ttl = Duration.ofMinutes(1); }
        else if (r.status() >= 400) rules = RobotsRules.allowAll();
        else rules = RobotsRules.parse(r.body(), props.agentToken());
        cache.put(origin, new Entry(rules, clock.instant().plus(ttl)));
        return rules;
    }
}
