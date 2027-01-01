package com.jkbootup.adclicks.aggregator.stream;

import com.jkbootup.adclicks.aggregator.core.Click;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Reads the raw events. Unknown fields are ignored, so a collector may add fields before the aggregator knows them. */
public final class ClickCodec {
    static final JsonMapper JSON = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();

    private ClickCodec() {}

    public static Click read(byte[] value) {
        if (value == null) throw new IllegalArgumentException("empty record");
        Click c = JSON.readValue(value, Click.class);
        if (c.clickId() == null || c.adId() == null || c.device() == null || c.ip() == null || c.agent() == null) {
            throw new IllegalArgumentException("a required text field is missing");
        }
        if (c.issuedAt() <= 0 || c.clickedAt() <= 0 || c.receivedAt() <= 0 || c.priceMicros() < 0) {
            throw new IllegalArgumentException("a number is missing or out of range");
        }
        return c;
    }

    public static byte[] write(Click c) {
        return JSON.writeValueAsBytes(c);
    }
}
