package com.jkbootup.ratelimiter.rules;

import com.jkbootup.ratelimiter.algo.Algorithm;
import com.jkbootup.ratelimiter.algo.Rule;
import com.jkbootup.ratelimiter.config.RateLimitProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Validated, immutable set of rules. An invalid configuration stops the service from starting; it never half-applies. */
@Component
public class RuleRegistry {
    public static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    private final Map<String, ConfiguredRule> rules;

    public RuleRegistry(RateLimitProperties props) {
        Map<String, ConfiguredRule> map = new LinkedHashMap<>();
        for (var p : props.rules()) {
            if (p.id() == null || !ID.matcher(p.id()).matches()) throw new IllegalArgumentException("invalid rule id: " + p.id());
            if (p.algorithm() == null) throw new IllegalArgumentException("rule " + p.id() + ": algorithm is required");
            if (p.period() == null) throw new IllegalArgumentException("rule " + p.id() + ": period is required");
            long burst = p.burst() != null ? p.burst() : p.limit();
            Rule rule;
            try {
                rule = new Rule(p.id(), p.algorithm(), p.limit(), p.period(), p.algorithm() == Algorithm.TOKEN_BUCKET ? burst : p.limit());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("rule " + p.id() + ": " + e.getMessage(), e);
            }
            if (map.put(p.id(), new ConfiguredRule(rule, p.failurePolicy() == null ? FailurePolicy.OPEN : p.failurePolicy())) != null) {
                throw new IllegalArgumentException("duplicate rule id: " + p.id());
            }
        }
        this.rules = Map.copyOf(map);
    }

    public Optional<ConfiguredRule> find(String id) {
        return Optional.ofNullable(rules.get(id));
    }

    public int size() {
        return rules.size();
    }
}
