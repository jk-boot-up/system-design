package com.jkbootup.video.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Command lines for ffprobe and ffmpeg, as argument lists (never a shell string: nothing from the user is ever interpreted by a shell). */
public final class Ffmpeg {
    /** What we need to know about a source. */
    public record Probe(int width, int height, double durationSeconds, boolean hasAudio, int fps) {}

    private Ffmpeg() {}

    public static List<String> probe(Path source) {
        return List.of("ffprobe", "-v", "error", "-print_format", "json", "-show_streams", "-show_format", source.toString());
    }

    /**
     * One HLS rendition: H.264 + AAC, 4-second segments, a keyframe every 2 seconds exactly ({@code -g}, {@code -sc_threshold 0}) so every
     * rendition cuts segments at the same instants. That alignment is what lets a player switch rendition at any segment boundary
     * without a glitch. {@code fps} is the source frame rate rounded; the GOP length is 2 * fps.
     */
    public static List<String> hlsRendition(Path source, Path outDir, Ladder.Rendition r, int fps, boolean hasAudio) {
        int gop = Math.max(1, fps * 2);
        List<String> c = new ArrayList<>(List.of("ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y", "-i", source.toString(),
                "-map", "0:v:0", "-vf", "scale=" + r.width() + ":" + r.height() + ",format=yuv420p",
                "-c:v", "libx264", "-profile:v", "main", "-preset", "veryfast",
                "-b:v", r.rung().videoKbps() + "k", "-maxrate", (int) (r.rung().videoKbps() * 1.1) + "k", "-bufsize", (r.rung().videoKbps() * 2) + "k",
                "-g", String.valueOf(gop), "-keyint_min", String.valueOf(gop), "-sc_threshold", "0"));
        if (hasAudio) c.addAll(List.of("-map", "0:a:0", "-c:a", "aac", "-b:a", r.rung().audioKbps() + "k", "-ac", "2"));
        c.addAll(List.of("-f", "hls", "-hls_time", "4", "-hls_playlist_type", "vod", "-hls_flags", "independent_segments",
                "-hls_segment_filename", outDir.resolve("seg_%05d.ts").toString(), outDir.resolve("index.m3u8").toString()));
        return c;
    }

    public static List<String> poster(Path source, Path out, double atSeconds, int width) {
        return List.of("ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y", "-ss", String.valueOf(atSeconds), "-i", source.toString(),
                "-frames:v", "1", "-vf", "scale=" + width + ":-2", out.toString());
    }
}
