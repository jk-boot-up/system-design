package com.jkbootup.judge;

import java.time.Duration;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("judge")
public record JudgeProperties(String tokenSecret, String runnerToken, boolean devTokens, Duration tokenTtl, Set<String> adminUsers, int maxSourceBytes, int maxPendingPerUser,
                              int testsPerTask, Duration lease, int maxAttempts, Duration sweepInterval, boolean seedProblems, double targetQueueSeconds, int minRunners, int maxRunners) {
    public JudgeProperties {
        if (runnerToken == null || runnerToken.length() < 32) throw new IllegalStateException("judge.runner-token needs at least 32 characters");
    }
}
