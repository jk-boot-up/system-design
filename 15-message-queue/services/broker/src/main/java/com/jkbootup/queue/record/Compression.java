package com.jkbootup.queue.record;

import java.io.ByteArrayOutputStream;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** The payload of a batch is compressed as a whole by the producer and unpacked only by the consumer. The broker never looks inside. */
public enum Compression {
    NONE, DEFLATE;

    private static final int MAX_UNPACKED = 64 << 20;       // a small hostile batch must not unpack to gigabytes

    byte[] pack(byte[] data, int length) {
        var out = new ByteArrayOutputStream(length / 2 + 64);
        var deflater = new Deflater(Deflater.BEST_SPEED, true);
        try {
            deflater.setInput(data, 0, length);
            deflater.finish();
            byte[] chunk = new byte[8192];
            while (!deflater.finished()) out.write(chunk, 0, deflater.deflate(chunk));
        } finally {
            deflater.end();                                 // native memory: do not wait for the garbage collector
        }
        return out.toByteArray();
    }

    static byte[] unpack(byte[] data) {
        var out = new ByteArrayOutputStream(data.length * 3);
        var inflater = new Inflater(true);
        try {
            inflater.setInput(data);
            byte[] chunk = new byte[8192];
            while (!inflater.finished()) {
                int n = inflater.inflate(chunk);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw new CorruptBatchException("compressed payload ends early");
                out.write(chunk, 0, n);
                if (out.size() > MAX_UNPACKED) throw new CorruptBatchException("payload unpacks to more than " + MAX_UNPACKED + " bytes");
            }
        } catch (DataFormatException e) {
            throw new CorruptBatchException("compressed payload is damaged: " + e.getMessage());
        } finally {
            inflater.end();
        }
        return out.toByteArray();
    }
}
