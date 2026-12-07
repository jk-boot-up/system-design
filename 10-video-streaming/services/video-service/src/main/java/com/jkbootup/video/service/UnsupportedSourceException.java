package com.jkbootup.video.service;

/** The file is not something we can play: retrying will not help. */
public class UnsupportedSourceException extends java.io.IOException {
    public UnsupportedSourceException(String m) { super(m); }
}
