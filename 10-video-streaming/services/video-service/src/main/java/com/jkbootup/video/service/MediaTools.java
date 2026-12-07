package com.jkbootup.video.service;

import com.jkbootup.video.core.Ffmpeg;
import com.jkbootup.video.core.Ladder;
import java.io.IOException;
import java.nio.file.Path;

/** The part that needs the ffmpeg binaries. Faked in tests that are about the pipeline rather than the encoder. */
public interface MediaTools {
    Ffmpeg.Probe probe(Path source) throws IOException;

    /** Writes outDir/index.m3u8 and seg_*.ts for one rendition. */
    void encode(Path source, Path outDir, Ladder.Rendition r, Ffmpeg.Probe probe) throws IOException;

    void poster(Path source, Path out, double atSeconds) throws IOException;
}
