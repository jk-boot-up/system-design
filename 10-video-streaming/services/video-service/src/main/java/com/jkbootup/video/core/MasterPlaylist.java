package com.jkbootup.video.core;

import java.util.List;

/** Builds the HLS master playlist: one EXT-X-STREAM-INF entry per rendition, lowest bandwidth first, pointing at that rendition's media playlist. */
public final class MasterPlaylist {
    private MasterPlaylist() {}

    public static String build(List<Ladder.Rendition> renditions) {
        StringBuilder sb = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-INDEPENDENT-SEGMENTS\n");
        renditions.stream().sorted(java.util.Comparator.comparingInt(r -> r.rung().bandwidthBps())).forEach(r ->
                sb.append("#EXT-X-STREAM-INF:BANDWIDTH=").append(r.rung().bandwidthBps())
                        .append(",AVERAGE-BANDWIDTH=").append(r.rung().averageBandwidthBps())
                        .append(",RESOLUTION=").append(r.width()).append('x').append(r.height())
                        .append(",CODECS=\"avc1.4d401f,mp4a.40.2\",NAME=\"").append(r.name()).append("\"\n")
                        .append(r.name()).append("/index.m3u8\n"));
        return sb.toString();
    }
}
