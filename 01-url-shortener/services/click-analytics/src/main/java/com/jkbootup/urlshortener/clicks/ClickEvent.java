package com.jkbootup.urlshortener.clicks;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.regex.Pattern;

/** A click as published by redirect-service: link key, time, coarse client class. No personal data. */
public record ClickEvent(String key, long ts, String client) {
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{3,32}");

    public boolean valid() {
        return key != null && KEY.matcher(key).matches() && ts > 0;
    }

    public LocalDate day() {
        return Instant.ofEpochMilli(ts).atZone(ZoneOffset.UTC).toLocalDate();
    }
}
