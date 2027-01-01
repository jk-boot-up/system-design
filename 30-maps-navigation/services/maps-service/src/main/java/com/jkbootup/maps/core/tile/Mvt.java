package com.jkbootup.maps.core.tile;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the Mapbox Vector Tile format, version 2, byte by byte. The format is a small Protocol Buffers message, and the part we need fits on one
 * page, so a generated library is not worth its weight. Coordinates are whole numbers inside a square of 4096; each point is stored as the step
 * from the one before, which makes most of them one or two bytes.
 */
public final class Mvt {
    public static final int EXTENT = 4096;
    public static final int POINT = 1, LINE = 2, POLYGON = 3;

    private final ByteArrayOutputStream tile = new ByteArrayOutputStream();

    public Layer layer(String name) { return new Layer(name); }

    public byte[] bytes() { return tile.toByteArray(); }

    public final class Layer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final Map<String, Integer> keys = new LinkedHashMap<>();
        private final Map<Object, Integer> values = new LinkedHashMap<>();
        private int features;

        private Layer(String name) {
            varint(out, 15 << 3);
            varint(out, 2);
            bytes(out, 1, name.getBytes(StandardCharsets.UTF_8));
        }

        /** @param parts lines or rings (without repeating the starting point) as x, y, x, y ... in tile units */
        public void feature(int type, List<int[]> parts, Object... attributes) {
            ByteArrayOutputStream f = new ByteArrayOutputStream(), tags = new ByteArrayOutputStream(), geometry = new ByteArrayOutputStream();
            for (int i = 0; i < attributes.length; i += 2) {
                varint(tags, keys.computeIfAbsent((String) attributes[i], k -> keys.size()));
                varint(tags, values.computeIfAbsent(attributes[i + 1], k -> values.size()));
            }
            int x = 0, y = 0;
            for (int[] p : parts) {
                varint(geometry, 1 << 3 | 1);                                  // move to, once
                for (int i = 0; i < p.length; i += 2) {
                    if (i == 2) varint(geometry, (p.length / 2 - 1) << 3 | 2); // line to, for all the others
                    varint(geometry, zigzag(p[i] - x));
                    varint(geometry, zigzag(p[i + 1] - y));
                    x = p[i];
                    y = p[i + 1];
                }
                if (type == POLYGON) varint(geometry, 1 << 3 | 7);             // close
            }
            bytes(f, 2, tags.toByteArray());
            varint(f, 3 << 3);
            varint(f, type);
            bytes(f, 4, geometry.toByteArray());
            bytes(out, 2, f.toByteArray());
            features++;
        }

        public void end() {
            if (features == 0) return;                                         // the format does not allow empty layers
            keys.keySet().forEach(k -> bytes(out, 3, k.getBytes(StandardCharsets.UTF_8)));
            for (Object v : values.keySet()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                if (v instanceof String s) bytes(b, 1, s.getBytes(StandardCharsets.UTF_8));
                else { varint(b, 5 << 3); varint(b, ((Number) v).longValue()); }
                bytes(out, 4, b.toByteArray());
            }
            varint(out, 5 << 3);
            varint(out, EXTENT);
            bytes(tile, 3, out.toByteArray());
        }
    }

    static int zigzag(int v) { return v << 1 ^ v >> 31; }

    private static void bytes(ByteArrayOutputStream o, int field, byte[] b) {
        varint(o, (long) field << 3 | 2);
        varint(o, b.length);
        o.writeBytes(b);
    }

    private static void varint(ByteArrayOutputStream o, long v) {
        while ((v & ~0x7FL) != 0) { o.write((int) (v & 0x7F | 0x80)); v >>>= 7; }
        o.write((int) v);
    }
}
