package com.jkbootup.video.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class CoreTest {
    // ---- ladder
    private static List<String> names(int w, int h) { return Ladder.forSource(w, h).stream().map(Ladder.Rendition::name).toList(); }

    @Test
    void theLadderNeverUpscales() {
        assertThat(names(1920, 1080)).containsExactly("240p", "360p", "480p", "720p", "1080p");
        assertThat(names(1280, 720)).containsExactly("240p", "360p", "480p", "720p");
        assertThat(names(854, 480)).containsExactly("240p", "360p", "480p");
        assertThat(names(3840, 2160)).containsExactly("240p", "360p", "480p", "720p", "1080p");       // 4K is capped at 1080p
    }

    @Test
    void aTinySourceStillGetsTheLowestRung() {
        assertThat(names(160, 120)).containsExactly("240p");                                           // played upscaled rather than not at all
        assertThat(Ladder.forSource(160, 120).get(0).height()).isEqualTo(240);
    }

    @Test
    void portraitVideoIsLaddeByItsShortSideAndKeepsItsAspectRatio() {
        var r = Ladder.forSource(1080, 1920);
        assertThat(r.stream().map(Ladder.Rendition::name)).containsExactly("240p", "360p", "480p", "720p", "1080p");
        var p720 = r.stream().filter(x -> x.name().equals("720p")).findFirst().orElseThrow();
        assertThat(p720.width()).isEqualTo(720);
        assertThat(p720.height()).isEqualTo(1280);
    }

    @Test
    void dimensionsAreAlwaysEven() {
        for (var r : Ladder.forSource(1366, 768)) {
            assertThat(r.width() % 2).as(r.name()).isZero();
            assertThat(r.height() % 2).as(r.name()).isZero();
        }
        assertThat(Ladder.forSource(1366, 768).get(0).height()).isEqualTo(240);
        assertThat(Ladder.forSource(1366, 768).get(0).width()).isEqualTo(426);                          // 1366 * 240/768 = 426.9
    }

    @Test
    void bitratesRiseWithTheLadder() {
        var rungs = Ladder.RUNGS;
        for (int i = 1; i < rungs.size(); i++) assertThat(rungs.get(i).bandwidthBps()).isGreaterThan(rungs.get(i - 1).bandwidthBps());
        assertThat(rungs.get(0).bandwidthBps()).isEqualTo((int) ((400 + 64) * 1000L * 1.1));
    }

    @Test
    void refusesAbsurdSources() {
        assertThatThrownBy(() -> Ladder.forSource(8, 8)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---- master playlist
    @Test
    void theMasterPlaylistListsEveryRenditionLowestBandwidthFirst() {
        String m = MasterPlaylist.build(Ladder.forSource(1280, 720));
        assertThat(m).startsWith("#EXTM3U\n#EXT-X-VERSION:3");
        assertThat(m.lines().filter(l -> l.startsWith("#EXT-X-STREAM-INF")).count()).isEqualTo(4);
        assertThat(m).contains("RESOLUTION=426x240", "RESOLUTION=1280x720", "240p/index.m3u8", "720p/index.m3u8");
        assertThat(m.indexOf("240p/index.m3u8")).isLessThan(m.indexOf("720p/index.m3u8"));
        assertThat(m).contains("BANDWIDTH=" + Ladder.RUNGS.get(3).bandwidthBps() + ",AVERAGE-BANDWIDTH=" + Ladder.RUNGS.get(3).averageBandwidthBps());
    }

    // ---- ffmpeg commands
    @Test
    void theRenditionCommandAlignsKeyframesAcrossRenditionsAndUsesNoShell() {
        var r720 = Ladder.forSource(1280, 720).get(3);
        List<String> c = Ffmpeg.hlsRendition(Path.of("/tmp/in.mp4"), Path.of("/tmp/out/720p"), r720, 30, true);
        assertThat(c.get(0)).isEqualTo("ffmpeg");
        assertThat(c).containsSequence("-g", "60").containsSequence("-keyint_min", "60").containsSequence("-sc_threshold", "0");     // a keyframe every 2 s
        assertThat(c).containsSequence("-hls_time", "4").containsSequence("-b:v", "2800k").containsSequence("-c:a", "aac");
        assertThat(c.stream().anyMatch(a -> a.contains("scale=1280:720"))).isTrue();
        assertThat(Ffmpeg.hlsRendition(Path.of("/tmp/in.mp4"), Path.of("/tmp/out"), r720, 24, false)).doesNotContain("-c:a").containsSequence("-g", "48");
        // a hostile file name is one argument, never parsed
        assertThat(Ffmpeg.probe(Path.of("/tmp/a; rm -rf ~.mp4"))).contains("/tmp/a; rm -rf ~.mp4".replace('/', java.io.File.separatorChar));
    }

    // ---- ffprobe parsing
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void parsesFfprobeOutput() {
        String out = """
                {"streams":[{"codec_type":"video","width":1920,"height":1080,"avg_frame_rate":"30000/1001"},{"codec_type":"audio"}],
                 "format":{"duration":"125.5"}}""";
        var p = ProbeParser.parse(JSON, out);
        assertThat(p.width()).isEqualTo(1920);
        assertThat(p.height()).isEqualTo(1080);
        assertThat(p.durationSeconds()).isEqualTo(125.5);
        assertThat(p.hasAudio()).isTrue();
        assertThat(p.fps()).isEqualTo(30);
    }

    @Test
    void aRotatedPhoneVideoIsPortrait() {
        String out = """
                {"streams":[{"codec_type":"video","width":1920,"height":1080,"avg_frame_rate":"30/1","side_data_list":[{"rotation":-90}]}],"format":{"duration":"10"}}""";
        var p = ProbeParser.parse(JSON, out);
        assertThat(p.width()).isEqualTo(1080);
        assertThat(p.height()).isEqualTo(1920);
        assertThat(p.hasAudio()).isFalse();
    }

    @Test
    void rejectsAudioOnlyCoverArtAndEmptyFiles() {
        assertThatThrownBy(() -> ProbeParser.parse(JSON, "{\"streams\":[{\"codec_type\":\"audio\"}],\"format\":{\"duration\":\"5\"}}")).isInstanceOf(ProbeParser.UnsupportedMediaException.class).hasMessageContaining("no video");
        assertThatThrownBy(() -> ProbeParser.parse(JSON, "{\"streams\":[{\"codec_type\":\"video\",\"width\":500,\"height\":500,\"disposition\":{\"attached_pic\":1}}],\"format\":{\"duration\":\"5\"}}")).isInstanceOf(ProbeParser.UnsupportedMediaException.class);
        assertThatThrownBy(() -> ProbeParser.parse(JSON, "{\"streams\":[{\"codec_type\":\"video\",\"width\":500,\"height\":500}],\"format\":{}}")).isInstanceOf(ProbeParser.UnsupportedMediaException.class).hasMessageContaining("duration");
        assertThatThrownBy(() -> ProbeParser.parse(JSON, "{}")).isInstanceOf(ProbeParser.UnsupportedMediaException.class);
    }
}
