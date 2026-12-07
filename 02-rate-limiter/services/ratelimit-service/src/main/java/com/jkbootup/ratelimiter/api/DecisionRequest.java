package com.jkbootup.ratelimiter.api;

public record DecisionRequest(String rule, String key, Long cost) {}
