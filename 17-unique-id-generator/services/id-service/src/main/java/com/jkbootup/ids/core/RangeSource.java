package com.jkbootup.ids.core;

/** Hands out ranges that never overlap, also between processes. An answer that got lost only leaves a gap. */
@FunctionalInterface
public interface RangeSource {
    IdRange reserve(String tag, long size);
}
