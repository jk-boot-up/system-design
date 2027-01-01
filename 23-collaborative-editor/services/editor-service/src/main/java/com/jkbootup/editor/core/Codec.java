package com.jkbootup.editor.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32C;

/**
 * The stored form of updates and snapshots. Numbers take as few bytes as they need, seven bits in each; a letter is a number too, so plain English
 * costs one byte a letter. The form starts with a version and ends with a checksum: a damaged snapshot must be noticed, not opened.
 *
 * <pre>
 * update    1 | site | operation count | operations
 *             insert   0 or 1 (left or right) | counter | parent site | parent counter | length | letters
 *             delete   2 | counter | range count | (site | start | length)…
 * snapshot  1 | site count | (site | next counter)… | block count | blocks
 *             block    flags | site | start | [parent site | parent counter] | length | [letters]
 *             flags    1 right child · 2 deleted · 4 the parent is this site's previous character, and is left out
 * both      … | CRC-32C of everything before, four bytes
 * </pre>
 */
public final class Codec {
    private static final int VERSION = 1;
    private static final int RIGHT = 1;
    private static final int DELETED = 2;
    private static final int FOLLOWS = 4;

    private Codec() { }

    public static byte[] encode(Update update) {
        Out out = new Out(64);
        out.number(VERSION);
        out.number(update.site());
        out.number(update.ops().size());
        for (Op op : update.ops()) {
            switch (op) {
                case Op.Insert in -> {
                    out.number(in.side() == Side.LEFT ? 0 : 1);
                    out.number(in.counter());
                    out.number(in.parent().site());
                    out.number(in.parent().counter());
                    out.text(in.text());
                }
                case Op.Delete del -> {
                    out.number(2);
                    out.number(del.counter());
                    out.number(del.ranges().size());
                    for (Op.Range r : del.ranges()) {
                        out.number(r.site());
                        out.number(r.start());
                        out.number(r.length());
                    }
                }
            }
        }
        return out.sealed();
    }

    public static Update decodeUpdate(byte[] bytes) {
        In in = new In(bytes);
        in.version();
        int site = in.number();
        int count = in.number();
        List<Op> ops = new ArrayList<>(Math.min(count, 1_000));
        for (int i = 0; i < count; i++) {
            int kind = in.number();
            int counter = in.number();
            if (kind == 2) {
                int n = in.number();
                List<Op.Range> ranges = new ArrayList<>(Math.min(n, 1_000));
                for (int j = 0; j < n; j++) ranges.add(new Op.Range(in.number(), in.number(), in.number()));
                ops.add(new Op.Delete(counter, ranges));
            } else {
                ops.add(new Op.Insert(counter, new Id(in.number(), in.number()), kind == 0 ? Side.LEFT : Side.RIGHT, in.text(in.number())));
            }
        }
        return new Update(site, ops);
    }

    public static byte[] encode(Replica replica) {
        Out out = new Out(1_024 + replica.doc().length());
        out.number(VERSION);
        out.number(replica.versions().size());
        replica.versions().forEach((site, next) -> {
            out.number(site);
            out.number(next);
        });
        out.number(replica.doc().blockCount());
        replica.doc().forEachBlock(b -> {
            boolean follows = b.start() > 0 && b.parent().equals(new Id(b.site(), b.start() - 1));
            out.number((b.side() == Side.RIGHT ? RIGHT : 0) | (b.text() == null ? DELETED : 0) | (follows ? FOLLOWS : 0));
            out.number(b.site());
            out.number(b.start());
            if (!follows) {
                out.number(b.parent().site());
                out.number(b.parent().counter());
            }
            if (b.text() == null) out.number(b.length());
            else out.text(b.text());
        });
        return out.sealed();
    }

    public static Replica decodeReplica(byte[] bytes) {
        In in = new In(bytes);
        in.version();
        Map<Integer, Integer> versions = new TreeMap<>();
        for (int i = in.number(); i > 0; i--) versions.put(in.number(), in.number());
        int count = in.number();
        List<BlockRecord> blocks = new ArrayList<>(Math.min(count, 100_000));
        for (int i = 0; i < count; i++) {
            int flags = in.number();
            int site = in.number();
            int start = in.number();
            Id parent = (flags & FOLLOWS) != 0 ? new Id(site, start - 1) : new Id(in.number(), in.number());
            int length = in.number();
            String text = (flags & DELETED) != 0 ? null : in.text(length);
            blocks.add(new BlockRecord(site, start, length, parent, (flags & RIGHT) != 0 ? Side.RIGHT : Side.LEFT, text));
        }
        return new Replica(SequenceDoc.fromBlocks(blocks), versions);
    }

    private static final class Out {
        private byte[] bytes;
        private int size;

        Out(int capacity) {
            bytes = new byte[capacity];
        }

        void number(int n) {
            if (size + 5 > bytes.length) bytes = java.util.Arrays.copyOf(bytes, bytes.length * 2 + 5);
            while ((n & ~0x7F) != 0) {
                bytes[size++] = (byte) (n | 0x80);
                n >>>= 7;
            }
            bytes[size++] = (byte) n;
        }

        void text(String s) {
            number(s.length());
            for (int i = 0; i < s.length(); i++) number(s.charAt(i));
        }

        byte[] sealed() {
            CRC32C crc = new CRC32C();
            crc.update(bytes, 0, size);
            byte[] out = java.util.Arrays.copyOf(bytes, size + 4);
            for (int i = 0; i < 4; i++) out[size + i] = (byte) (crc.getValue() >>> (8 * i));
            return out;
        }
    }

    private static final class In {
        private final byte[] bytes;
        private final int end;
        private int at;

        In(byte[] bytes) {
            this.bytes = bytes;
            this.end = bytes.length - 4;
            if (end < 1) throw new CorruptDataException("only " + bytes.length + " bytes");
            CRC32C crc = new CRC32C();
            crc.update(bytes, 0, end);
            for (int i = 0; i < 4; i++) {
                if (bytes[end + i] != (byte) (crc.getValue() >>> (8 * i))) throw new CorruptDataException("the checksum does not match");
            }
        }

        void version() {
            int v = number();
            if (v != VERSION) throw new CorruptDataException("version " + v + " is not known");
        }

        int number() {
            int n = 0;
            for (int shift = 0; shift < 35; shift += 7) {
                if (at >= end) throw new CorruptDataException("ends too early");
                byte b = bytes[at++];
                n |= (b & 0x7F) << shift;
                if (b >= 0) return n;
            }
            throw new CorruptDataException("a number is too long");
        }

        String text(int length) {
            if (length < 0 || length > end - at) throw new CorruptDataException("a text is longer than the data");
            StringBuilder s = new StringBuilder(length);
            for (int i = 0; i < length; i++) s.append((char) number());
            return s.toString();
        }
    }
}
