package com.jkbootup.maps.core;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reads a vector tile back, written from the format's description and not from the writer, so a shared mistake would have to be made twice. */
public final class MvtReader {
    public record Feature(int type, Map<String, Object> attributes, List<List<int[]>> parts) {}

    private final byte[] b;
    private int at;
    private final int end;

    private MvtReader(byte[] b, int from, int end) { this.b = b; this.at = from; this.end = end; }

    public static Map<String, List<Feature>> read(byte[] tile) {
        Map<String, List<Feature>> layers = new HashMap<>();
        MvtReader r = new MvtReader(tile, 0, tile.length);
        while (r.at < r.end) {
            if (r.varint() != (3 << 3 | 2)) throw new IllegalStateException("not a layer");
            r.sub().layer(layers);
        }
        return layers;
    }

    private long varint() {
        long v = 0;
        for (int s = 0; ; s += 7) { byte x = b[at++]; v |= (long) (x & 0x7F) << s; if (x >= 0) return v; }
    }

    private MvtReader sub() { int n = (int) varint(); at += n; return new MvtReader(b, at - n, at); }
    private String text() { return new String(b, at, end - at, StandardCharsets.UTF_8); }

    private void layer(Map<String, List<Feature>> layers) {
        String name = null;
        long version = 0, extent = 0;
        List<MvtReader> features = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        while (at < end) {
            int tag = (int) varint();
            switch (tag >> 3) {
                case 15 -> version = varint();
                case 1 -> name = sub().text();
                case 2 -> features.add(sub());
                case 3 -> keys.add(sub().text());
                case 4 -> { MvtReader v = sub(); int t = (int) v.varint(); values.add(t >> 3 == 1 ? v.sub().text() : (Object) v.varint()); }
                case 5 -> extent = varint();
                default -> throw new IllegalStateException("unknown field " + tag);
            }
        }
        if (version != 2 || extent != 4096) throw new IllegalStateException("version " + version + ", extent " + extent);
        List<Feature> l = new ArrayList<>();
        for (MvtReader f : features) l.add(f.feature(keys, values));
        layers.put(name, l);
    }

    private Feature feature(List<String> keys, List<Object> values) {
        int type = 0;
        Map<String, Object> attributes = new HashMap<>();
        List<List<int[]>> parts = new ArrayList<>();
        while (at < end) {
            int tag = (int) varint();
            switch (tag >> 3) {
                case 2 -> { MvtReader t = sub(); while (t.at < t.end) attributes.put(keys.get((int) t.varint()), values.get((int) t.varint())); }
                case 3 -> type = (int) varint();
                case 4 -> {
                    MvtReader m = sub();
                    int x = 0, y = 0;
                    while (m.at < m.end) {
                        int c = (int) m.varint(), n = c >> 3;
                        if ((c & 7) == 7) continue;
                        for (int i = 0; i < n; i++) {
                            int dx = (int) m.varint(), dy = (int) m.varint();
                            x += dx >>> 1 ^ -(dx & 1);
                            y += dy >>> 1 ^ -(dy & 1);
                            if ((c & 7) == 1) parts.add(new ArrayList<>());
                            parts.getLast().add(new int[] {x, y});
                        }
                    }
                }
                default -> throw new IllegalStateException("unknown field " + tag);
            }
        }
        return new Feature(type, attributes, parts);
    }
}
