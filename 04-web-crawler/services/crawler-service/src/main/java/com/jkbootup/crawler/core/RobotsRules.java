package com.jkbootup.crawler.core;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A robots.txt parser following RFC 9309: the group for the most specific matching user-agent token wins (else {@code *}); within
 * it the longest matching rule wins and, on a tie, Allow beats Disallow; {@code *} and a trailing {@code $} are supported; an empty
 * Disallow allows everything. {@code Crawl-delay} (not in the RFC but widely used) is honoured.
 */
public final class RobotsRules {
    private record Rule(boolean allow, String pattern) {
        boolean matches(String path) {
            return RobotsRules.matches(pattern, path);
        }
    }

    private final List<Rule> rules;
    private final Duration crawlDelay;

    private RobotsRules(List<Rule> rules, Duration crawlDelay) {
        this.rules = rules;
        this.crawlDelay = crawlDelay;
    }

    /** Everything allowed: used when robots.txt is absent (404) as RFC 9309 prescribes. */
    public static RobotsRules allowAll() { return new RobotsRules(List.of(), Duration.ZERO); }

    /** Everything refused: used when robots.txt cannot be fetched because of a server error (5xx), per RFC 9309 §2.3.1.4. */
    public static RobotsRules disallowAll() { return new RobotsRules(List.of(new Rule(false, "/")), Duration.ZERO); }

    public static RobotsRules parse(String body, String agentToken) {
        String agent = agentToken.toLowerCase(Locale.ROOT);
        List<Rule> specific = new ArrayList<>(), wildcard = new ArrayList<>();
        Duration specificDelay = null, wildcardDelay = null;
        boolean inSpecific = false, inWildcard = false, previousWasAgent = false, specificSeen = false;
        for (String raw : body.split("\r?\n")) {
            String line = raw.contains("#") ? raw.substring(0, raw.indexOf('#')) : raw;
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            String field = line.substring(0, colon).strip().toLowerCase(Locale.ROOT), value = line.substring(colon + 1).strip();
            if (field.equals("user-agent")) {
                if (!previousWasAgent) { inSpecific = false; inWildcard = false; }
                String v = value.toLowerCase(Locale.ROOT);
                if (v.equals("*")) inWildcard = true;
                else if (!v.isEmpty() && agent.startsWith(v)) { inSpecific = true; specificSeen = true; }
                previousWasAgent = true;
                continue;
            }
            previousWasAgent = false;
            switch (field) {
                case "allow", "disallow" -> {
                    if (value.isEmpty()) break;                       // "Disallow:" with no value allows everything: adds no rule
                    Rule r = new Rule(field.equals("allow"), value);
                    if (inSpecific) specific.add(r);
                    if (inWildcard) wildcard.add(r);
                }
                case "crawl-delay" -> {
                    try {
                        Duration d = Duration.ofMillis((long) (Double.parseDouble(value) * 1000));
                        if (inSpecific) specificDelay = d;
                        if (inWildcard) wildcardDelay = d;
                    } catch (NumberFormatException ignored) { }
                }
                default -> { }
            }
        }
        return specificSeen ? new RobotsRules(specific, specificDelay == null ? Duration.ZERO : specificDelay)
                : new RobotsRules(wildcard, wildcardDelay == null ? Duration.ZERO : wildcardDelay);
    }

    public boolean isAllowed(String pathAndQuery) {
        Rule best = null;
        for (Rule r : rules) {
            if (!r.matches(pathAndQuery)) continue;
            if (best == null || r.pattern.length() > best.pattern.length() || (r.pattern.length() == best.pattern.length() && r.allow && !best.allow)) best = r;
        }
        return best == null || best.allow;
    }

    public Duration crawlDelay() { return crawlDelay; }

    static boolean matches(String pattern, String path) {
        boolean anchored = pattern.endsWith("$");
        String p = anchored ? pattern.substring(0, pattern.length() - 1) : pattern;
        return match(p, 0, path, 0, anchored);
    }

    private static boolean match(String p, int pi, String s, int si, boolean anchored) {
        while (pi < p.length()) {
            char c = p.charAt(pi);
            if (c == '*') {
                while (pi < p.length() && p.charAt(pi) == '*') pi++;
                if (pi == p.length()) return true;
                for (int k = si; k <= s.length(); k++) if (match(p, pi, s, k, anchored)) return true;
                return false;
            }
            if (si >= s.length() || s.charAt(si) != c) return false;
            pi++;
            si++;
        }
        return !anchored || si == s.length();
    }
}
