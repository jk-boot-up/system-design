package com.jkbootup.ratelimiter.rules;

import com.jkbootup.ratelimiter.algo.Rule;

public record ConfiguredRule(Rule rule, FailurePolicy failurePolicy) {}
