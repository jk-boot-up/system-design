package com.jkbootup.video.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jkbootup.video.core.Ffmpeg;
import com.jkbootup.video.core.Ladder;
import com.jkbootup.video.service.MediaTools;
import com.jkbootup.video.service.TranscodeWorker;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Real PostgreSQL; a fake encoder (the real ffmpeg runs in the compose smoke test). Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@SpringBootTest(properties = {"video.token-secret=0123456789abcdef0123456789abcdef", "video.dev-tokens=true", "video.worker-enabled=false", "video.max-source-mb=1", "video.lease-ttl=10m",
        "video.max-attempts=3", "video.fs-root=build/it-data"})
@AutoConfigureMockMvc
class VideoIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
    }

    static final class MutableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-06T10:00:00Z"));
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId z) { return this; }
        public Instant instant() { return now.get(); }
        void advance(Duration d) { now.updateAndGet(i -> i.plus(d)); }
    }

    /** Behaves per the first byte of the "video": 'g' good 1280x720, 'b' broken (IOException), 'u' unsupported, 'l' too long. */
    static final class FakeTools implements MediaTools {
        final AtomicInteger encodes = new AtomicInteger();
        public Ffmpeg.Probe probe(Path source) throws IOException {
            byte kind = Files.readAllBytes(source)[0];
            if (kind == 'u') throw new com.jkbootup.video.service.UnsupportedSourceException("the file has no video stream");
            if (kind == 'l') return new Ffmpeg.Probe(1280, 720, 99999, true, 30);
            return new Ffmpeg.Probe(1280, 720, 10, true, 30);
        }
        public void encode(Path source, Path outDir, Ladder.Rendition r, Ffmpeg.Probe p) throws IOException {
            if (Files.readAllBytes(source)[0] == 'b') throw new IOException("encoder crashed");
            encodes.incrementAndGet();
            Files.createDirectories(outDir);
            Files.writeString(outDir.resolve("index.m3u8"), "#EXTM3U\n#EXT-X-ENDLIST\n");
            Files.write(outDir.resolve("seg_00000.ts"), new byte[] {0x47, 1, 2, 3});
        }
        public void poster(Path source, Path out, double at) throws IOException { Files.write(out, new byte[] {(byte) 0xff, (byte) 0xd8}); }
    }

    @TestConfiguration
    static class Config {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }
        @Bean @Primary FakeTools fakeTools() { return new FakeTools(); }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MutableClock clock;
    @Autowired FakeTools tools;
    @Autowired TranscodeWorker worker;
    @Autowired com.jkbootup.video.service.VideoStore store;

    private record Resp(int status, JsonNode body, org.springframework.mock.web.MockHttpServletResponse raw) {}

    private Resp call(MockHttpServletRequestBuilder b, String token) throws Exception {
        if (token != null) b.header("Authorization", "Bearer " + token);
        var r = mvc.perform(b).andReturn().getResponse();
        String s = r.getContentAsString();
        JsonNode body = null;
        if (!s.isEmpty() && r.getContentType() != null && r.getContentType().contains("json")) body = json.readTree(s);
        return new Resp(r.getStatus(), body, r);
    }

    private String token(String user) throws Exception {
        return json.readTree(mvc.perform(post("/api/v1/dev/token").contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"" + user + "\"}")).andReturn().getResponse().getContentAsString()).get("token").asString();
    }

    private String create(String token, String title) throws Exception {
        return call(post("/api/v1/videos").contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"" + title + "\"}"), token).body().get("id").asString();
    }

    private Resp upload(String token, String id, char kind, int size) throws Exception {
        byte[] data = new byte[size];
        data[0] = (byte) kind;
        return call(put("/api/v1/videos/" + id + "/source").contentType("video/mp4").content(data), token);
    }

    private String status(String id) throws Exception { return call(get("/api/v1/videos/" + id), null).body().get("status").asString(); }

    /** Runs the worker until the queue is empty (other tests leave nothing queued, but be safe). */
    private void drain() { while (worker.runOnce()) { /* keep going */ } }

    @Test
    void anUploadIsEncodedIntoALadderAndPlaysThroughTheCdnEndpoints() throws Exception {
        String t = token("alice" + System.nanoTime());
        String id = create(t, "My video");
        assertThat(status(id)).isEqualTo("UPLOADING");
        Resp up = upload(t, id, 'g', 2000);
        assertThat(up.status()).isEqualTo(202);
        assertThat(up.body().get("status").asString()).isEqualTo("QUEUED");
        assertThat(up.body().get("playbackUrl").isNull()).isTrue();
        assertThat(call(get("/api/v1/play/" + id + "/master.m3u8"), null).status()).isEqualTo(404);       // not ready: nothing to play

        drain();

        JsonNode v = call(get("/api/v1/videos/" + id), null).body();
        assertThat(v.get("status").asString()).isEqualTo("READY");
        assertThat(v.get("renditions").toString()).isEqualTo("[\"240p\",\"360p\",\"480p\",\"720p\"]");
        assertThat(v.get("durationSeconds").asDouble()).isEqualTo(10.0);
        Resp master = call(get(v.get("playbackUrl").asString()), null);
        assertThat(master.status()).isEqualTo(200);
        assertThat(master.raw().getContentAsString()).contains("#EXT-X-STREAM-INF", "720p/index.m3u8", "RESOLUTION=1280x720");
        assertThat(master.raw().getHeader("Cache-Control")).contains("max-age=300").doesNotContain("immutable");
        Resp seg = call(get("/api/v1/play/" + id + "/720p/seg_00000.ts"), null);
        assertThat(seg.status()).isEqualTo(200);
        assertThat(seg.raw().getHeader("Cache-Control")).contains("max-age=31536000").contains("immutable");
        assertThat(seg.raw().getContentType()).isEqualTo("video/mp2t");
        assertThat(call(get("/api/v1/play/" + id + "/poster.jpg"), null).status()).isEqualTo(200);
        assertThat(call(get("/api/v1/play/" + id + "/1080p/index.m3u8"), null).status()).isEqualTo(404);      // never encoded: no upscaling
    }

    @Test
    void onlyTheOwnerUploadsOnlyOnceAndLimitsApply() throws Exception {
        String a = token("a" + System.nanoTime()), b = token("b" + System.nanoTime());
        String id = create(a, "x");
        assertThat(upload(b, id, 'g', 100).status()).isEqualTo(403);
        assertThat(call(put("/api/v1/videos/" + id + "/source").contentType("text/html").content(new byte[10]), a).status()).isEqualTo(415);
        assertThat(upload(a, id, 'g', 2 * 1024 * 1024).body().get("code").asString()).isEqualTo("TOO_LARGE");
        assertThat(status(id)).isEqualTo("UPLOADING");                                                    // the failed attempts did not consume the upload
        assertThat(call(put("/api/v1/videos/" + id + "/source").contentType("video/mp4").content(new byte[0]), a).body().get("code").asString()).isEqualTo("EMPTY_UPLOAD");
        assertThat(upload(a, id, 'g', 100).status()).isEqualTo(202);
        assertThat(upload(a, id, 'g', 100).body().get("code").asString()).isEqualTo("ALREADY_UPLOADED");
        assertThat(call(post("/api/v1/videos").contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"\"}"), a).body().get("code").asString()).isEqualTo("INVALID_TITLE");
        assertThat(call(post("/api/v1/videos").contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"x\"}"), null).status()).isEqualTo(401);
        drain();
    }

    @Test
    void aCrashingEncoderIsRetriedThenGivenUp() throws Exception {
        String t = token("c" + System.nanoTime());
        String id = create(t, "broken");
        upload(t, id, 'b', 100);
        assertThat(worker.runOnce()).isTrue();
        assertThat(status(id)).isEqualTo("QUEUED");                                                       // back in the queue for another try
        assertThat(worker.runOnce()).isTrue();
        assertThat(status(id)).isEqualTo("QUEUED");
        assertThat(worker.runOnce()).isTrue();                                                            // third attempt
        JsonNode v = call(get("/api/v1/videos/" + id), null).body();
        assertThat(v.get("status").asString()).isEqualTo("FAILED");
        assertThat(v.get("error").asString()).contains("encoder crashed");
        assertThat(worker.runOnce()).isFalse();
    }

    @Test
    void anUnplayableFileFailsAtOnceAndAnOverlongOneToo() throws Exception {
        String t = token("d" + System.nanoTime());
        String id = create(t, "audio only"), id2 = create(t, "long");
        upload(t, id, 'u', 100);
        upload(t, id2, 'l', 100);
        drain();
        assertThat(call(get("/api/v1/videos/" + id), null).body().get("status").asString()).isEqualTo("FAILED");
        assertThat(call(get("/api/v1/videos/" + id), null).body().get("error").asString()).contains("unsupported");
        assertThat(call(get("/api/v1/videos/" + id2), null).body().get("error").asString()).contains("longer than");
    }

    @Test
    void aWorkerThatDiesLosesItsLeaseAndAnotherTakesTheJob() throws Exception {
        String t = token("e" + System.nanoTime());
        String id = create(t, "abandoned");
        upload(t, id, 'g', 100);
        var first = store.claim(clock.instant(), Duration.ofMinutes(10));
        assertThat(first).isPresent();                                                                    // a worker holds the job and then "dies"
        assertThat(status(id)).isEqualTo("PROCESSING");
        assertThat(worker.runOnce()).isFalse();                                                           // lease still valid: nobody else may take it
        clock.advance(Duration.ofMinutes(11));
        drain();
        assertThat(status(id)).isEqualTo("READY");
    }

    @Test
    void twoWorkersNeverTakeTheSameJob() throws Exception {
        String t = token("f" + System.nanoTime());
        for (int i = 0; i < 6; i++) upload(t, create(t, "n" + i), 'g', 50);
        int before = tools.encodes.get();
        var threads = new java.util.ArrayList<Thread>();
        for (int i = 0; i < 4; i++) threads.add(Thread.ofVirtual().start(this::drain));
        for (Thread th : threads) th.join();
        assertThat(tools.encodes.get() - before).isEqualTo(6 * 4);                                         // 6 videos x 4 renditions, none twice
    }

    @Test
    void deletingRemovesTheVideoAndItsFiles() throws Exception {
        String t = token("g" + System.nanoTime());
        String id = create(t, "gone");
        upload(t, id, 'g', 100);
        drain();
        assertThat(call(get("/api/v1/play/" + id + "/master.m3u8"), null).status()).isEqualTo(200);
        assertThat(call(delete("/api/v1/videos/" + id), token("someoneelse")).status()).isEqualTo(403);
        assertThat(call(delete("/api/v1/videos/" + id), t).status()).isEqualTo(204);
        assertThat(call(get("/api/v1/videos/" + id), null).status()).isEqualTo(404);
        assertThat(call(get("/api/v1/play/" + id + "/master.m3u8"), null).status()).isEqualTo(404);
    }

    @Test
    void playbackPathsAreWhitelisted() throws Exception {
        String t = token("h" + System.nanoTime());
        String id = create(t, "x");
        upload(t, id, 'g', 100);
        drain();
        for (String bad : new String[] {"src", "720p/seg_1.ts", "720p/../master.m3u8", "9999p/index.m3u8", "master.m3u8.bak"}) {
            assertThat(call(get("/api/v1/play/" + id + "/" + bad), null).status()).as(bad).isIn(400, 404);
        }
        assertThat(call(get("/api/v1/play/not-a-uuid/master.m3u8"), null).status()).isEqualTo(404);
    }
}
