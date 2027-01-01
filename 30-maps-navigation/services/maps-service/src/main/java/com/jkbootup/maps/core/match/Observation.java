package com.jkbootup.maps.core.match;

/**
 * "This vehicle covered so many metres of this road in so much time." Vehicle, road and start time together name the fact, so receiving it twice
 * can be noticed.
 */
public record Observation(long vehicle, int edge, long fromMillis, double metres, int millis) {}
