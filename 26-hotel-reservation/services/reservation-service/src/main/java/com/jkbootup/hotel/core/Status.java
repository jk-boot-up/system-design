package com.jkbootup.hotel.core;

import java.util.Set;

/** The life of a reservation, and which counter of the night it stands in. */
public enum Status {
    HELD, PAYING, CONFIRMED, CHECKED_IN, CHECKED_OUT, EXPIRED, RELEASED, CANCELLED, NO_SHOW, WALKED;

    /** PAYING never goes to EXPIRED directly: money may have moved, so its nights stay taken until the provider has answered. */
    public Set<Status> next() {
        return switch (this) {
            case HELD -> Set.of(PAYING, EXPIRED, RELEASED);
            case PAYING -> Set.of(CONFIRMED, HELD);
            case CONFIRMED -> Set.of(CHECKED_IN, CANCELLED, NO_SHOW, WALKED);
            case CHECKED_IN -> Set.of(CHECKED_OUT);
            case CHECKED_OUT, EXPIRED, RELEASED, CANCELLED, NO_SHOW, WALKED -> Set.of();
        };
    }

    public boolean isHeld() { return this == HELD || this == PAYING; }
    public boolean isSold() { return this == CONFIRMED || this == CHECKED_IN; }
    public boolean isFinal() { return next().isEmpty(); }

    public Status to(Status target) {
        if (!next().contains(target)) throw new IllegalStateException(this + " cannot become " + target);
        return target;
    }
}
