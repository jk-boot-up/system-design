package com.jkbootup.queue.record;

import java.nio.charset.StandardCharsets;

/** One message as a consumer sees it. A null value is a tombstone: "this key is gone". */
public record Message(long offset, long timestamp, byte[] key, byte[] value) {

    public String keyText() {
        return key == null ? null : new String(key, StandardCharsets.UTF_8);
    }

    public String valueText() {
        return value == null ? null : new String(value, StandardCharsets.UTF_8);
    }
}
