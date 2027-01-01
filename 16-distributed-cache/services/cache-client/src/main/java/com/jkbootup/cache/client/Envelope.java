package com.jkbootup.cache.client;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * What is stored for a key: a format byte, how long the load took (the early refresh needs it), and the payload. "It does not exist"
 * is stored too: without that, requests for ids that do not exist would all go to the database, which is an easy attack.
 */
public record Envelope(boolean absent, int loadMillis, byte[] payload) {
    private static final byte PRESENT = 1, ABSENT = 2;

    public byte[] encode() {
        byte[] p = absent ? new byte[0] : payload;
        return ByteBuffer.allocate(5 + p.length).put(absent ? ABSENT : PRESENT).putInt(loadMillis).put(p).array();
    }

    /** Null when the bytes are not ours, for example written by a version with another format: the caller treats that as a miss. */
    public static Envelope decode(byte[] bytes) {
        if (bytes.length < 5 || (bytes[0] != PRESENT && bytes[0] != ABSENT)) return null;
        return new Envelope(bytes[0] == ABSENT, ByteBuffer.wrap(bytes, 1, 4).getInt(),
                bytes[0] == ABSENT ? null : Arrays.copyOfRange(bytes, 5, bytes.length));
    }
}
