package com.jkbootup.proximity.friends.core;

/** What friends may know: already snapped when {@code approximate}. {@code at} is the server's clock in milliseconds. */
public record Position(String user, Geo.Spot spot, long at, boolean approximate) {}
