package com.jkbootup.urlshortener.redirect.clicks;

/** Receives one click per served redirect. Must never block or throw: counting is not allowed to slow or fail a redirect (ADR 0005). */
public interface ClickSink {
    void record(String key, String userAgent);

    ClickSink NOOP = (key, userAgent) -> {};
}
