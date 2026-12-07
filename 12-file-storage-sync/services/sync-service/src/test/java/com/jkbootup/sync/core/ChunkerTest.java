package com.jkbootup.sync.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.sync.service.SyncService;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChunkerTest {
    static byte[] random(int n, long seed) {
        byte[] b = new byte[n];
        new Random(seed).nextBytes(b);
        return b;
    }

    static Set<String> hashes(byte[] data, List<Chunker.Span> spans) {
        Set<String> out = new HashSet<>();
        for (var s : spans) out.add(SyncService.sha256(Arrays.copyOfRange(data, s.offset(), s.offset() + s.length())));
        return out;
    }

    static List<Chunker.Span> fixed(byte[] data, int size) {
        var out = new java.util.ArrayList<Chunker.Span>();
        for (int p = 0; p < data.length; p += size) out.add(new Chunker.Span(p, Math.min(size, data.length - p)));
        return out;
    }

    final Chunker small = new Chunker(4 * 1024, 16 * 1024, 64 * 1024);

    @Test
    void chunksCoverTheInputExactlyAndStayWithinTheLimits() {
        byte[] data = random(2_000_000, 1);
        var spans = small.split(data);
        int pos = 0;
        for (int i = 0; i < spans.size(); i++) {
            assertThat(spans.get(i).offset()).isEqualTo(pos);
            pos += spans.get(i).length();
            assertThat(spans.get(i).length()).isLessThanOrEqualTo(64 * 1024);
            if (i < spans.size() - 1) assertThat(spans.get(i).length()).isGreaterThanOrEqualTo(4 * 1024);
        }
        assertThat(pos).isEqualTo(data.length);
        assertThat(small.split(data)).isEqualTo(spans);                                           // deterministic
        double avg = (double) data.length / spans.size();
        assertThat(avg).isBetween(8_000.0, 32_000.0);                                              // near the 16 KiB target
    }

    @Test
    void insertingBytesAtTheFrontChangesOnlyTheFirstChunksNotEverythingAfter() {
        byte[] a = random(2_000_000, 2);
        byte[] b = new byte[a.length + 100];
        System.arraycopy(random(100, 3), 0, b, 0, 100);
        System.arraycopy(a, 0, b, 100, a.length);
        var ca = small.split(a);
        var cb = small.split(b);
        Set<String> ha = hashes(a, ca), hb = hashes(b, cb);
        long shared = hb.stream().filter(ha::contains).count();
        assertThat(shared).as("chunks of the edited file already known").isGreaterThanOrEqualTo(cb.size() - 4);
        // fixed-size chunks: the same insertion shifts every boundary, nothing is shared
        long fixedShared = hashes(b, fixed(b, 16 * 1024)).stream().filter(hashes(a, fixed(a, 16 * 1024))::contains).count();
        assertThat(fixedShared).isLessThanOrEqualTo(1);
    }

    @Test
    void anEditInTheMiddleChangesAtMostAFewChunks() {
        byte[] a = random(2_000_000, 4);
        byte[] b = a.clone();
        for (int i = 0; i < 50; i++) b[1_000_000 + i] ^= 0x5a;
        Set<String> ha = hashes(a, small.split(a));
        var cb = small.split(b);
        long changed = hashes(b, cb).stream().filter(h -> !ha.contains(h)).count();
        assertThat(changed).isBetween(1L, 3L);
    }

    @Test
    void tinyAndEmptyInputs() {
        assertThat(small.split(new byte[0])).isEmpty();
        assertThat(small.split(random(100, 5))).containsExactly(new Chunker.Span(0, 100));
        assertThatThrownBy(() -> new Chunker(10, 100, 1000)).isInstanceOf(IllegalArgumentException.class);   // avg must be a power of two
    }

    @Test
    void identicalContentInTwoFilesSharesEveryChunk() {
        byte[] a = random(500_000, 6);
        assertThat(hashes(a, small.split(a))).isEqualTo(hashes(a.clone(), small.split(a.clone())));
    }

    @Test
    void pathsAreValidatedAndConflictedCopiesNamed() {
        assertThat(Paths.normalize("/docs/a.txt")).isEqualTo("/docs/a.txt");
        for (String bad : new String[] {"docs/a", "/a//b", "/a/../b", "/a/./b", "/a/", "/a\\b", "/a\nb", "", "/" + "x".repeat(300)})
            assertThatThrownBy(() -> Paths.normalize(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        assertThat(Paths.normalize("/café.txt")).isEqualTo("/café.txt");           // composed and decomposed é are one name
        LocalDate d = LocalDate.of(2026, 12, 7);
        assertThat(Paths.conflictedCopy("/docs/report.txt", "laptop", d, 1)).isEqualTo("/docs/report (conflicted copy from laptop 2026-12-07).txt");
        assertThat(Paths.conflictedCopy("/docs/report.txt", "laptop", d, 2)).isEqualTo("/docs/report (conflicted copy from laptop 2026-12-07 2).txt");
        assertThat(Paths.conflictedCopy("/Makefile", "pc", d, 1)).isEqualTo("/Makefile (conflicted copy from pc 2026-12-07)");
        assertThat(Paths.conflictedCopy("/.bashrc", "pc", d, 1)).isEqualTo("/.bashrc (conflicted copy from pc 2026-12-07)");
    }
}
