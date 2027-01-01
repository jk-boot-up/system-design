package com.jkbootup.exchange.core;

import java.nio.ByteBuffer;
import java.util.zip.CRC32C;

/**
 * CRC-32C over a part of a buffer. The processor computes this checksum in hardware. An instance and the buffer view it reads belong to one
 * thread, because the calculation moves the view's position.
 */
public final class Crc {
    private final CRC32C crc = new CRC32C();

    public int of(ByteBuffer b, int at, int length) {
        crc.reset();
        b.limit(at + length).position(at);
        crc.update(b);
        b.clear();
        return (int) crc.getValue();
    }
}
