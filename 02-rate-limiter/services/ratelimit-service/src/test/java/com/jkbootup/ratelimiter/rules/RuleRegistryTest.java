package com.jkbootup.ratelimiter.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.ratelimiter.algo.Algorithm;
import com.jkbootup.ratelimiter.config.RateLimitProperties;
import com.jkbootup.ratelimiter.config.RateLimitProperties.RuleProperties;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuleRegistryTest {
    private RuleRegistry registry(RuleProperties... rules) {
        return new RuleRegistry(new RateLimitProperties(List.of(rules), 1, null));
    }

    private static RuleProperties rule(String id, Algorithm a, long limit, Duration period, Long burst, FailurePolicy p) {
        return new RuleProperties(id, a, limit, period, burst, p);
    }

    @Test
    void defaultsBurstToTheLimitAndThePolicyToFailOpen() {
        var r = registry(rule("api", Algorithm.TOKEN_BUCKET, 10, Duration.ofSeconds(1), null, null)).find("api").orElseThrow();
        assertThat(r.rule().burst()).isEqualTo(10);
        assertThat(r.failurePolicy()).isEqualTo(FailurePolicy.OPEN);
    }

    @Test
    void unknownRulesAreAbsent() {
        assertThat(registry().find("nope")).isEmpty();
    }

    @Test
    void invalidConfigurationStopsStartup() {
        assertThatThrownBy(() -> registry(rule("Bad Id", Algorithm.TOKEN_BUCKET, 1, Duration.ofSeconds(1), null, null))).hasMessageContaining("invalid rule id");
        assertThatThrownBy(() -> registry(rule("a", Algorithm.TOKEN_BUCKET, 0, Duration.ofSeconds(1), null, null))).hasMessageContaining("rule a");
        assertThatThrownBy(() -> registry(rule("a", Algorithm.TOKEN_BUCKET, 1, Duration.ZERO, null, null))).hasMessageContaining("rule a");
        assertThatThrownBy(() -> registry(rule("a", null, 1, Duration.ofSeconds(1), null, null))).hasMessageContaining("algorithm");
        assertThatThrownBy(() -> registry(rule("a", Algorithm.TOKEN_BUCKET, 1, null, null, null))).hasMessageContaining("period");
        assertThatThrownBy(() -> registry(
                rule("a", Algorithm.TOKEN_BUCKET, 1, Duration.ofSeconds(1), null, null),
                rule("a", Algorithm.SLIDING_WINDOW, 1, Duration.ofSeconds(1), null, null))).hasMessageContaining("duplicate");
    }
}
