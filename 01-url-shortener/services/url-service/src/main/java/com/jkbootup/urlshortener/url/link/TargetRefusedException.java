package com.jkbootup.urlshortener.url.link;

/** The URL is valid but must not be shortened (maps to 422 TARGET_REFUSED). */
public class TargetRefusedException extends RuntimeException {
    public TargetRefusedException(String message) { super(message); }
}
