package com.jkbootup.urlshortener.url.link;

/** The target is not a usable URL (maps to 400 INVALID_URL). */
public class InvalidUrlException extends RuntimeException {
    public InvalidUrlException(String message) { super(message); }
}
