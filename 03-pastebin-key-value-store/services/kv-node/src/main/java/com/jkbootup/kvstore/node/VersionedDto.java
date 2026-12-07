package com.jkbootup.kvstore.node;

import com.jkbootup.kvstore.core.VectorClock;
import com.jkbootup.kvstore.core.Versioned;

/** Wire form of a version. {@code value == null} is a tombstone. */
public record VersionedDto(String value, String clock, long expiresAtMs, long writtenAtMs) {
    static VersionedDto of(Versioned v) {
        return new VersionedDto(v.value(), v.clock().encode(), v.expiresAtMs(), v.writtenAtMs());
    }

    Versioned toVersioned() {
        return new Versioned(value, VectorClock.decode(clock), expiresAtMs, writtenAtMs);
    }
}
