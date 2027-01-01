package com.jkbootup.scheduler.core;

import java.time.Instant;

/** The time that decides when jobs fire. In production it follows the database clock, never the clock of this computer. */
@FunctionalInterface
public interface TimeSource {
    long millis();

    default Instant now() { return Instant.ofEpochMilli(millis()); }
}
