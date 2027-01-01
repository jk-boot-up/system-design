package com.jkbootup.editor.core;

/** Stored bytes are not what was written. */
public final class CorruptDataException extends RuntimeException {
    public CorruptDataException(String message) {
        super(message);
    }
}
