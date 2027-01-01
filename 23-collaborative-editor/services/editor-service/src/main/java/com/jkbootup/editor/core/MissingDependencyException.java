package com.jkbootup.editor.core;

/** An operation names a character that this replica has not seen. */
public final class MissingDependencyException extends RuntimeException {
    public MissingDependencyException(String message) {
        super(message);
    }
}
