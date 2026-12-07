package com.jkbootup.video.service;

import com.jkbootup.video.VideoProperties;
import com.jkbootup.video.core.Ffmpeg;
import com.jkbootup.video.core.Ladder;
import com.jkbootup.video.core.MasterPlaylist;
import com.jkbootup.video.storage.BlobStore;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Turns an uploaded source into an HLS ladder. A video is a job row; any number of workers on any number of nodes call {@link #runOnce()}.
 * The claim is atomic (SKIP LOCKED), a worker that dies loses its lease and another picks the job up, and the output is written under the
 * video's own prefix before the row flips to READY, so a reader never sees a half-built video.
 */
@Component
public class TranscodeWorker {
    private static final Logger log = LoggerFactory.getLogger(TranscodeWorker.class);

    private final VideoStore store;
    private final BlobStore blobs;
    private final MediaTools tools;
    private final VideoProperties props;
    private final Clock clock;

    TranscodeWorker(VideoStore store, BlobStore blobs, MediaTools tools, VideoProperties props, Clock clock) {
        this.store = store;
        this.blobs = blobs;
        this.tools = tools;
        this.props = props;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${video.worker-interval:2s}")
    void tick() {
        if (!props.workerEnabled()) return;
        try { while (runOnce()) { /* drain */ } } catch (RuntimeException e) { log.warn("worker: {}", e.toString()); }
    }

    /** @return true if a job was taken (so the caller may try for another) */
    public boolean runOnce() {
        Optional<VideoStore.Video> claimed = store.claim(clock.instant(), props.leaseTtl());
        if (claimed.isEmpty()) return false;
        VideoStore.Video v = claimed.get();
        Path work = null;
        try {
            work = Files.createTempDirectory("video-" + v.id());
            Path src = work.resolve("source");
            blobs.downloadTo("src/" + v.id(), src);
            Ffmpeg.Probe probe = tools.probe(src);
            if (probe.durationSeconds() > props.maxDurationMinutes() * 60.0) throw new UnsupportedSourceException("longer than " + props.maxDurationMinutes() + " minutes");
            List<Ladder.Rendition> ladder = Ladder.forSource(probe.width(), probe.height());
            blobs.deletePrefix("hls/" + v.id());                                          // a previous failed attempt may have left files
            for (Ladder.Rendition r : ladder) {
                Path out = work.resolve(r.name());
                tools.encode(src, out, r, probe);
                try (Stream<Path> files = Files.list(out)) {
                    for (Path f : files.sorted().toList()) {
                        boolean pl = f.getFileName().toString().endsWith(".m3u8");
                        blobs.putFile("hls/" + v.id() + "/" + r.name() + "/" + f.getFileName(), f, pl ? "application/vnd.apple.mpegurl" : "video/mp2t");
                    }
                }
            }
            Path poster = work.resolve("poster.jpg");
            tools.poster(src, poster, Math.min(1.0, probe.durationSeconds() / 2));
            blobs.putFile("hls/" + v.id() + "/poster.jpg", poster, "image/jpeg");
            Path master = work.resolve("master.m3u8");                                       // last: its existence means every rendition is complete
            Files.writeString(master, MasterPlaylist.build(ladder), StandardCharsets.UTF_8);
            blobs.putFile("hls/" + v.id() + "/master.m3u8", master, "application/vnd.apple.mpegurl");
            store.ready(v.id(), probe.width(), probe.height(), probe.durationSeconds(), String.join(",", ladder.stream().map(Ladder.Rendition::name).toList()), clock.instant());
            log.info("video {} ready: {}", v.id(), ladder.stream().map(Ladder.Rendition::name).toList());
        } catch (UnsupportedSourceException e) {
            store.failed(v.id(), "unsupported: " + e.getMessage(), true, props.maxAttempts(), clock.instant());
        } catch (IOException | RuntimeException e) {
            log.warn("video {} attempt {} failed: {}", v.id(), v.attempts(), e.toString());
            store.failed(v.id(), String.valueOf(e.getMessage()), false, props.maxAttempts(), clock.instant());
        } finally {
            if (work != null) deleteQuietly(work);
        }
        return true;
    }

    private static void deleteQuietly(Path dir) {
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        } catch (IOException ignored) { /* temp dir: best effort */ }
    }
}
