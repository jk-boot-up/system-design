package com.jkbootup.kvstore.core;

public class PeerUnavailableException extends Exception {
    public PeerUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }

    public PeerUnavailableException(String message) {
        super(message);
    }
}
