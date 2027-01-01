package com.jkbootup.cache.resp;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Reads RESP2, the text-framed protocol that Redis clients speak. Lengths are checked before memory is taken, because the bytes come
 * from outside: "$2000000000" must not make the node allocate two gigabytes.
 */
public final class RespReader {
    public static final int MAX_BULK = 1024 * 1024;
    public static final int MAX_ARGS = 1024;

    private final InputStream in;
    private final byte[] buf = new byte[16 * 1024];
    private int pos, limit;

    public RespReader(InputStream in) {
        this.in = in;
    }

    /** True while bytes that already arrived are waiting: the server uses it to answer a whole pipeline with one write. */
    public boolean hasBuffered() {
        return pos < limit;
    }

    /** A command (an array of byte strings), or null when the other side closed the connection between two commands. */
    public byte[][] readCommand() throws IOException {
        if (pos == limit && !fill()) return null;
        if (readByte() != '*') throw new IOException("protocol error: a command must be an array");
        int n = (int) readNumber(1, MAX_ARGS);
        byte[][] args = new byte[n][];
        for (int i = 0; i < n; i++) {
            if (readByte() != '$') throw new IOException("protocol error: arguments must be byte strings");
            args[i] = readBulk((int) readNumber(0, MAX_BULK));
        }
        return args;
    }

    /** A reply: String (status), RespError, Long, byte[] (or null), or Object[]. */
    public Object readReply() throws IOException {
        int type = readByte();
        switch (type) {
            case '+': return readLine();
            case '-': return new RespError(readLine());
            case ':': return readNumber(Long.MIN_VALUE, Long.MAX_VALUE);
            case '$': {
                long n = readNumber(-1, MAX_BULK);
                return n < 0 ? null : readBulk((int) n);
            }
            case '*': {
                long n = readNumber(-1, 1_000_000);
                if (n < 0) return null;
                Object[] items = new Object[(int) n];
                for (int i = 0; i < n; i++) items[i] = readReply();
                return items;
            }
            default: throw new IOException("protocol error: unknown reply type " + type);
        }
    }

    private byte[] readBulk(int n) throws IOException {
        byte[] out = new byte[n];
        int done = Math.min(n, limit - pos);
        System.arraycopy(buf, pos, out, 0, done);
        pos += done;
        while (done < n) {                       // a large value goes straight into its own array, not through the buffer
            int r = in.read(out, done, n - done);
            if (r < 0) throw new EOFException();
            done += r;
        }
        if (readByte() != '\r' || readByte() != '\n') throw new IOException("protocol error: byte string without line end");
        return out;
    }

    private long readNumber(long min, long max) throws IOException {
        int c = readByte();
        boolean negative = c == '-';
        if (negative) c = readByte();
        long n = 0;
        int digits = 0;
        while (c != '\r') {
            if (c < '0' || c > '9' || ++digits > 19) throw new IOException("protocol error: bad number");
            n = n * 10 + (c - '0');
            c = readByte();
        }
        if (readByte() != '\n' || digits == 0) throw new IOException("protocol error: bad number");
        if (negative) n = -n;
        if (n < min || n > max) throw new IOException("protocol error: length " + n + " is out of bounds");
        return n;
    }

    private String readLine() throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = readByte()) != '\r') {
            if (sb.length() > 64 * 1024) throw new IOException("protocol error: line too long");
            sb.append((char) c);
        }
        if (readByte() != '\n') throw new IOException("protocol error: bad line end");
        return new String(sb.toString().getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
    }

    private int readByte() throws IOException {
        if (pos == limit && !fill()) throw new EOFException();
        return buf[pos++] & 0xff;
    }

    private boolean fill() throws IOException {
        int n = in.read(buf, 0, buf.length);
        if (n <= 0) return false;
        pos = 0;
        limit = n;
        return true;
    }
}
