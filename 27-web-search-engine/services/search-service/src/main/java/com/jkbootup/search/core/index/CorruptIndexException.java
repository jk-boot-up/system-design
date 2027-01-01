package com.jkbootup.search.core.index;

/** The files on disk are not what was written. The answer is always the same: throw the copy away and build it again from the page log. */
public final class CorruptIndexException extends RuntimeException {
    public CorruptIndexException(String message) { super(message); }
}
