package com.jkbootup.queue.net;

import com.jkbootup.queue.log.LogSlice;
import java.nio.ByteBuffer;
import java.util.List;

/** An answer: an error code and a body made of buffers and regions of log files, in this order on the wire. */
public record Reply(ErrorCode error, List<Object> parts) {

    public static Reply of(Out body) { return new Reply(ErrorCode.NONE, List.of(body.done())); }

    public static Reply error(ErrorCode code, String message) { return new Reply(code, List.of(new Out().str(shortened(message)).done())); }

    private static String shortened(String s) { return s == null ? "" : s.substring(0, Math.min(s.length(), 500)); }

    int length() {
        long sum = 0;
        for (Object p : parts) sum += p instanceof LogSlice s ? s.length() : ((ByteBuffer) p).remaining();
        return Math.toIntExact(sum);
    }

    void release() {
        for (Object p : parts) if (p instanceof LogSlice s) s.close();
    }
}
