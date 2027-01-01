package com.jkbootup.ids.core;

/** The wall clock in Unix milliseconds. It may stand still, jump forward or jump back: nothing that gives out identifiers may trust it. */
@FunctionalInterface
public interface IdClock {
    long millis();
}
