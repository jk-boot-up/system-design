package com.jkbootup.auction.store;

import java.time.Instant;

/** The one clock that decides whether a bid is in time and whether an auction is over. */
public interface TimeSource {
    /** Must be called after the auction's row lock is held. */
    Instant now();
}
