package com.jkbootup.video.service;

import com.jkbootup.video.VideoProperties;
import com.jkbootup.video.core.Ffmpeg;
import com.jkbootup.video.core.Ladder;
import com.jkbootup.video.core.ProbeParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
class FfmpegTools implements MediaTools {
    private final ObjectMapper json;
    private final VideoProperties props;

    FfmpegTools(ObjectMapper json, VideoProperties props) {
        this.json = json;
        this.props = props;
    }

    private String run(List<String> cmd) throws IOException {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        byte[] out;
        try {
            out = p.getInputStream().readAllBytes();
            if (!p.waitFor(props.processTimeout().toSeconds(), TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException(cmd.get(0) + " timed out"); }
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        if (p.exitValue() != 0) throw new IOException(cmd.get(0) + " failed (" + p.exitValue() + "): " + new String(out).lines().limit(5).reduce("", (a, b) -> a + b + " | "));
        return new String(out);
    }

    @Override
    public Ffmpeg.Probe probe(Path source) throws IOException {
        try {
            return ProbeParser.parse(json, run(Ffmpeg.probe(source)));
        } catch (ProbeParser.UnsupportedMediaException e) {
            throw new UnsupportedSourceException(e.getMessage());
        } catch (IOException e) {
            if (e.getMessage() != null && e.getMessage().startsWith("ffprobe failed")) throw new UnsupportedSourceException("not a readable media file");      // ffprobe ran and rejected it: retrying cannot help
            throw e;
        }
    }

    @Override
    public void encode(Path source, Path outDir, Ladder.Rendition r, Ffmpeg.Probe probe) throws IOException {
        Files.createDirectories(outDir);
        run(Ffmpeg.hlsRendition(source, outDir, r, probe.fps(), probe.hasAudio()));
    }

    @Override
    public void poster(Path source, Path out, double at) throws IOException { run(Ffmpeg.poster(source, out, at, 640)); }
}
