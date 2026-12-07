package com.jkbootup.video.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The adaptive-bitrate ladder: which renditions to encode for a given source. A rendition is named by the length of the SHORT side of
 * the picture (so a portrait phone video gets the same ladder as landscape). Never upscale: a 480p source gets no 720p rung, which would
 * only cost storage and bandwidth. Always at least the lowest rung, so every video can play on a bad connection.
 */
public final class Ladder {
    public record Rung(String name, int shortSide, int videoKbps, int audioKbps) {
        public int bandwidthBps() { return (int) ((videoKbps + audioKbps) * 1000L * 1.1); }       // peak: 10 % above the average, as HLS expects
        public int averageBandwidthBps() { return (videoKbps + audioKbps) * 1000; }
    }

    public record Rendition(Rung rung, int width, int height) {
        public String name() { return rung.name(); }
    }

    public static final List<Rung> RUNGS = List.of(
            new Rung("240p", 240, 400, 64), new Rung("360p", 360, 800, 96), new Rung("480p", 480, 1400, 128),
            new Rung("720p", 720, 2800, 128), new Rung("1080p", 1080, 5000, 192));

    private Ladder() {}

    public static List<Rendition> forSource(int width, int height) {
        if (width < 16 || height < 16) throw new IllegalArgumentException("source too small");
        int shortSide = Math.min(width, height);
        List<Rendition> out = new ArrayList<>();
        for (Rung r : RUNGS) {
            if (r.shortSide() > shortSide && !out.isEmpty()) break;                       // no upscaling...
            if (r.shortSide() > shortSide) continue;                                       // ...but the lowest rung is kept even for tiny sources
            out.add(scaled(r, width, height));
        }
        if (out.isEmpty()) out.add(scaled(RUNGS.get(0), width, height));
        return out;
    }

    static Rendition scaled(Rung r, int srcW, int srcH) {
        double f = (double) r.shortSide() / Math.min(srcW, srcH);
        return new Rendition(r, even(Math.round(srcW * f)), even(Math.round(srcH * f)));
    }

    private static int even(long v) { return (int) Math.max(2, v - (v % 2)); }              // H.264 needs even dimensions
}
