package com.jkbootup.cache.resp;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Writes RESP2 into a buffer of its own. Nothing goes to the network before flush(), so many replies share one system call. */
public final class RespWriter {
    private final OutputStream out;
    private final byte[] buf = new byte[16 * 1024];
    private int pos;

    public RespWriter(OutputStream out) {
        this.out = out;
    }

    public void command(byte[]... args) throws IOException {
        header('*', args.length);
        for (byte[] a : args) bulk(a);
    }

    public void array(int n) throws IOException {
        header('*', n);
    }

    public void integer(long n) throws IOException {
        header(':', n);
    }

    public void bulk(byte[] value) throws IOException {
        if (value == null) {
            header('$', -1);
            return;
        }
        header('$', value.length);
        bytes(value);
        crlf();
    }

    public void bulk(String value) throws IOException {
        bulk(value.getBytes(StandardCharsets.UTF_8));
    }

    public void status(String text) throws IOException {
        line('+', text);
    }

    public void error(String text) throws IOException {
        line('-', text);
    }

    public void flush() throws IOException {
        if (pos > 0) out.write(buf, 0, pos);
        pos = 0;
        out.flush();
    }

    private void line(char type, String text) throws IOException {
        write((byte) type);
        // a line end inside the text would let its author forge a second reply
        bytes(text.replace('\r', ' ').replace('\n', ' ').getBytes(StandardCharsets.UTF_8));
        crlf();
    }

    private void header(char type, long n) throws IOException {
        write((byte) type);
        if (n >= 0 && n < 10) write((byte) ('0' + n));
        else bytes(Long.toString(n).getBytes(StandardCharsets.ISO_8859_1));
        crlf();
    }

    private void crlf() throws IOException {
        write((byte) '\r');
        write((byte) '\n');
    }

    private void write(byte b) throws IOException {
        if (pos == buf.length) drain();
        buf[pos++] = b;
    }

    private void bytes(byte[] b) throws IOException {
        if (b.length > buf.length - pos) {
            drain();
            if (b.length > buf.length) {
                out.write(b);
                return;
            }
        }
        System.arraycopy(b, 0, buf, pos, b.length);
        pos += b.length;
    }

    private void drain() throws IOException {
        out.write(buf, 0, pos);
        pos = 0;
    }
}
