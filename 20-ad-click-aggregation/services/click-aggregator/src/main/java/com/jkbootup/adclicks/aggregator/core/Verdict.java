package com.jkbootup.adclicks.aggregator.core;

/** What was decided about a click. Every raw click gets exactly one verdict, so the verdicts of a log always add up to its length. */
public enum Verdict {
    VALID,
    /** The same impression was already counted: a retry, a double tap, or a token used again. */
    DUPLICATE,
    /** The ad was shown more than the allowed time before the click. */
    STALE_IMPRESSION,
    /** Clicked sooner after the ad was shown than a person can. */
    TOO_FAST,
    /** The user agent says it is a crawler. */
    BOT_AGENT,
    /** Too many clicks from one device on one ad in a minute. */
    REPEAT_CLICKER,
    /** Too many clicks from one network address on one ad in a minute. */
    BUSY_ADDRESS,
    /** Good, but its window was already closed. Only a replay adds it to the bill. */
    LATE,
    /** Only a replay gives this: one device clicked very many different ads, which no single partition can see. */
    DEVICE_FARM
}
