package com.jkbootup.editor.core;

/** A block as it is stored or sent. {@code text} is null for a tombstone. */
public record BlockRecord(int site, int start, int length, Id parent, Side side, String text) {
}
