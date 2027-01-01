package com.jkbootup.exchange.core;

/** Receives the events of a command in order. The event object is used again right after the call. */
@FunctionalInterface
public interface EventSink {
    void on(Event e);
}
