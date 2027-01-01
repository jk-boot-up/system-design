package com.jkbootup.locks.client;

/**
 * A lock that was obtained. The token must go along with every write to whatever the lock protects.
 *
 * @param waitedMs how long the service let this client wait
 */
public record Grant(String lock, long token, long waitedMs) { }
