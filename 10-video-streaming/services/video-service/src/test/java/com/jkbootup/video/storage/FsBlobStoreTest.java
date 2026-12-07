package com.jkbootup.video.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FsBlobStoreTest {
    @TempDir Path dir;

    @Test
    void storesReadsAndDeletesByPrefix() throws Exception {
        var s = new FsBlobStore(dir);
        assertThat(s.put("hls/a/720p/seg_00001.ts", new ByteArrayInputStream(new byte[] {1, 2, 3}), 100, "video/mp2t")).isEqualTo(3);
        s.put("hls/a/master.m3u8", new ByteArrayInputStream("x".getBytes()), 100, "text/plain");
        s.put("hls/b/master.m3u8", new ByteArrayInputStream("y".getBytes()), 100, "text/plain");
        assertThat(s.get("hls/a/720p/seg_00001.ts")).isPresent();
        assertThat(s.get("hls/a/720p/seg_00001.ts").get().length()).isEqualTo(3);
        assertThat(s.get("hls/a/nothing")).isEmpty();
        s.deletePrefix("hls/a");
        assertThat(s.get("hls/a/master.m3u8")).isEmpty();
        assertThat(s.get("hls/b/master.m3u8")).isPresent();                                     // a sibling prefix is untouched
    }

    @Test
    void anOversizeUploadStoresNothingAndLeavesNoPartFile() throws Exception {
        var s = new FsBlobStore(dir);
        assertThatThrownBy(() -> s.put("src/x", new ByteArrayInputStream(new byte[1000]), 999, "video/mp4")).isInstanceOf(BlobStore.TooLargeException.class);
        assertThat(s.get("src/x")).isEmpty();
        try (var files = Files.walk(dir)) { assertThat(files.filter(Files::isRegularFile)).isEmpty(); }
    }

    @Test
    void anOverwriteIsAtomicAndReplacesTheOldBytes() throws Exception {
        var s = new FsBlobStore(dir);
        s.put("k/v", new ByteArrayInputStream(new byte[10]), 100, "a");
        s.put("k/v", new ByteArrayInputStream(new byte[4]), 100, "a");
        assertThat(s.get("k/v").get().length()).isEqualTo(4);
    }

    @Test
    void keysCannotEscapeTheRoot() throws Exception {
        var s = new FsBlobStore(dir);
        for (String bad : new String[] {"../x", "a/../../x", "/etc/passwd", "a//b", "a\\b", "", ".", "a/./b"}) {
            assertThatThrownBy(() -> s.put(bad, new ByteArrayInputStream(new byte[1]), 10, "x")).as(bad).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> s.get(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
