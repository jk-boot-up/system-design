package com.jkbootup.judge.runner.wire;

import com.jkbootup.judge.runner.core.Limits;
import com.jkbootup.judge.runner.core.Outcome;
import com.jkbootup.judge.runner.core.Stop;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The conversation between agent and sandbox over a Unix domain socket: a byte for the operation, then fields with their lengths. Every length is
 * checked before memory is reserved, because the far side runs next to hostile programs.
 */
public final class Wire {
    public static final byte PING = 1, COMPILE = 2, LOAD = 3, RUN = 4;
    public static final int MAX_FIELD = 16 * 1024 * 1024, MAX_FILES = 256;

    private Wire() { }

    public record Compiled(boolean ok, String message, long cpuMillis, Map<String, byte[]> files) { }

    public static void bytes(DataOutputStream out, byte[] b) throws IOException {
        out.writeInt(b.length);
        out.write(b);
    }

    public static byte[] bytes(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > MAX_FIELD) throw new IOException("field of " + n + " bytes refused");
        byte[] b = new byte[n];
        in.readFully(b);
        return b;
    }

    public static void text(DataOutputStream out, String s) throws IOException { bytes(out, s.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
    public static String text(DataInputStream in) throws IOException { return new String(bytes(in), java.nio.charset.StandardCharsets.UTF_8); }

    public static void files(DataOutputStream out, Map<String, byte[]> files) throws IOException {
        out.writeInt(files.size());
        for (var f : files.entrySet()) {
            text(out, f.getKey());
            bytes(out, f.getValue());
        }
    }

    public static Map<String, byte[]> files(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > MAX_FILES) throw new IOException(n + " files refused");
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) files.put(safeName(text(in)), bytes(in));
        return files;
    }

    /** A plain file name: it can never point out of the folder it is written to. */
    static String safeName(String name) throws IOException {
        if (!name.matches("[A-Za-z0-9_$][A-Za-z0-9_$.\\-]{0,200}") || name.contains("..")) throw new IOException("file name refused");
        return name;
    }

    public static void limits(DataOutputStream out, Limits l) throws IOException {
        out.writeLong(l.cpuMillis());
        out.writeLong(l.wallMillis());
        out.writeInt(l.memoryMb());
        out.writeInt(l.outputBytes());
        out.writeInt(l.processes());
    }

    public static Limits limits(DataInputStream in) throws IOException {
        return new Limits(in.readLong(), in.readLong(), in.readInt(), in.readInt(), in.readInt());
    }

    public static void outcome(DataOutputStream out, Outcome o) throws IOException {
        out.writeByte(o.stop().ordinal());
        out.writeInt(o.exitCode());
        out.writeLong(o.cpuMillis());
        out.writeLong(o.wallMillis());
        out.writeLong(o.memoryKb());
        out.writeInt(o.peakProcesses());
        bytes(out, o.output());
        text(out, o.stderr());
    }

    public static Outcome outcome(DataInputStream in) throws IOException {
        int stop = in.readByte();
        if (stop < 0 || stop >= Stop.values().length) throw new IOException("unknown reason to stop: " + stop);
        return new Outcome(Stop.values()[stop], in.readInt(), in.readLong(), in.readLong(), in.readLong(), in.readInt(), bytes(in), text(in));
    }

    public static void compiled(DataOutputStream out, Compiled c) throws IOException {
        out.writeBoolean(c.ok());
        text(out, c.message());
        out.writeLong(c.cpuMillis());
        files(out, c.files());
    }

    public static Compiled compiled(DataInputStream in) throws IOException {
        return new Compiled(in.readBoolean(), text(in), in.readLong(), files(in));
    }
}
