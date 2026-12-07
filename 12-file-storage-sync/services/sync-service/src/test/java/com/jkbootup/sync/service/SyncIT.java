package com.jkbootup.sync.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.sync.core.Chunker;
import com.jkbootup.sync.service.SyncService.ApiException;
import com.jkbootup.sync.service.SyncService.ChunkRef;
import com.jkbootup.sync.service.SyncService.CommitResult;
import com.jkbootup.sync.store.SyncStore;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Real PostgreSQL through Testcontainers, chunks in a temp directory. Run with: ./gradlew test -PwithContainers */
@Tag("containers")
@SpringBootTest(properties = {"sync.token-secret=0123456789abcdef0123456789abcdef", "sync.dev-tokens=true", "sync.gc-enabled=false", "sync.keep-versions=5", "sync.storage=fs"})
class SyncIT {
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");
    static final Path DIR;

    static {
        POSTGRES.start();
        try { DIR = Files.createTempDirectory("chunks"); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.datasource.username", POSTGRES::getUsername);
        r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("sync.fs-root", DIR::toString);
    }

    @Autowired SyncService service;
    @Autowired SyncStore store;
    @Autowired JdbcClient db;

    final Chunker chunker = new Chunker(4 * 1024, 16 * 1024, 64 * 1024);
    int n = 0;

    String user() { return "u" + (++n) + "x" + new Random().nextInt(1_000_000); }

    static byte[] random(int len, long seed) {
        byte[] b = new byte[len];
        new Random(seed).nextBytes(b);
        return b;
    }

    /** The reference client's upload: chunk, ask which chunks are missing, send only those, commit. Returns the result and how many chunks were sent. */
    record Pushed(CommitResult result, int chunks, int sent) {}

    Pushed push(String owner, String path, Integer base, String device, byte[] data) {
        List<ChunkRef> refs = new ArrayList<>();
        var bytesOf = new java.util.HashMap<String, byte[]>();
        for (var s : chunker.split(data)) {
            byte[] part = Arrays.copyOfRange(data, s.offset(), s.offset() + s.length());
            String h = SyncService.sha256(part);
            refs.add(new ChunkRef(h, part.length));
            bytesOf.put(h, part);
        }
        List<String> missing = service.missing(owner, refs.stream().map(ChunkRef::hash).toList());
        for (String h : missing) service.putChunk(owner, h, bytesOf.get(h));
        return new Pushed(service.commit(owner, path, base, device, refs), refs.size(), missing.size());
    }

    byte[] pull(String owner, String path, Integer version) {
        var info = service.info(owner, path, version);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String h : info.version().hashes()) out.writeBytes(service.getChunk(owner, h));
        return out.toByteArray();
    }

    @Test
    void aFileRoundTripsAndASmallEditUploadsOnlyTheChangedChunks() {
        String u = user();
        byte[] v1 = random(1_500_000, 11);
        var first = push(u, "/docs/big.bin", null, "laptop", v1);
        assertThat(first.result().version()).isEqualTo(1);
        assertThat(first.sent()).isEqualTo(first.chunks());
        assertThat(pull(u, "/docs/big.bin", null)).isEqualTo(v1);
        byte[] v2 = new byte[v1.length + 300];
        System.arraycopy(random(300, 12), 0, v2, 0, 300);                         // 300 bytes inserted at the front
        System.arraycopy(v1, 0, v2, 300, v1.length);
        var second = push(u, "/docs/big.bin", 1, "laptop", v2);
        assertThat(second.result().version()).isEqualTo(2);
        assertThat(second.sent()).as("only the chunks around the edit travel").isLessThanOrEqualTo(4);
        assertThat(second.chunks()).isGreaterThan(50);
        assertThat(pull(u, "/docs/big.bin", null)).isEqualTo(v2);
        assertThat(pull(u, "/docs/big.bin", 1)).isEqualTo(v1);                    // history is readable
        assertThat(service.versions(u, "/docs/big.bin")).hasSize(2);
    }

    @Test
    void identicalContentFromAnotherUserCostsNoStorageButStillHasToBeSent() {
        String a = user(), b = user();
        byte[] data = random(400_000, 21);
        push(a, "/x.bin", null, "pc", data);
        long before = store.stats().chunks();
        var chunksOfA = service.info(a, "/x.bin", null).version().hashes();
        assertThat(service.missing(b, chunksOfA)).as("b has not proven possession").containsExactlyElementsOf(chunksOfA.stream().distinct().toList());
        assertThatThrownBy(() -> service.getChunk(b, chunksOfA.get(0))).extracting("code").isEqualTo("CHUNK_NOT_FOUND");
        assertThatThrownBy(() -> service.commit(b, "/stolen.bin", null, "pc", List.of(new ChunkRef(chunksOfA.get(0), 100)))).extracting("code").isEqualTo("MISSING_CHUNKS");
        var pushed = push(b, "/y.bin", null, "pc", data);
        assertThat(pushed.sent()).isEqualTo(pushed.chunks());
        assertThat(store.stats().chunks()).as("no new chunk stored").isEqualTo(before);
        assertThat(pull(b, "/y.bin", null)).isEqualTo(data);
    }

    @Test
    void aChunkMustHashToItsName() {
        String u = user();
        byte[] part = random(1000, 31);
        assertThatThrownBy(() -> service.putChunk(u, SyncService.sha256(random(1000, 32)), part)).extracting("code").isEqualTo("HASH_MISMATCH");
        assertThatThrownBy(() -> service.putChunk(u, "xyz", part)).extracting("code").isEqualTo("INVALID_HASH");
        assertThatThrownBy(() -> service.putChunk(u, SyncService.sha256(new byte[0]), new byte[0])).extracting("code").isEqualTo("BAD_CHUNK_SIZE");
    }

    @Test
    void theSecondOfTwoConcurrentEditsBecomesAConflictedCopyAndNothingIsLost() {
        String u = user();
        push(u, "/doc.txt", null, "laptop", random(50_000, 41));
        var win = push(u, "/doc.txt", 1, "laptop", random(50_000, 42));
        var lose = push(u, "/doc.txt", 1, "phone", random(50_000, 43));            // also based on version 1
        assertThat(win.result().conflict()).isFalse();
        assertThat(lose.result().conflict()).isTrue();
        assertThat(lose.result().path()).startsWith("/doc (conflicted copy from phone ").endsWith(").txt");
        assertThat(pull(u, "/doc.txt", null)).isEqualTo(random(50_000, 42));
        assertThat(pull(u, lose.result().path(), null)).isEqualTo(random(50_000, 43));
        // retrying the very same commit (the response was lost) changes nothing
        var again = push(u, "/doc.txt", 2, "laptop", random(50_000, 42));
        assertThat(again.result().unchanged()).isTrue();
        assertThat(service.versions(u, "/doc.txt")).hasSize(2);
        var again2 = push(u, "/doc.txt", 1, "phone", random(50_000, 43));
        assertThat(again2.result().unchanged()).isTrue();
        assertThat(again2.result().path()).isEqualTo(lose.result().path());
    }

    @Test
    void tenDevicesEditTheSameFileFromTheSameVersionOneWinsNineAreKept() throws Exception {
        String u = user();
        push(u, "/shared.txt", null, "laptop", random(20_000, 50));
        AtomicInteger plain = new AtomicInteger(), conflicts = new AtomicInteger();
        List<Callable<Void>> jobs = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            int k = i;
            jobs.add(() -> {
                var r = push(u, "/shared.txt", 1, "dev" + k, random(20_000, 100 + k)).result();
                (r.conflict() ? conflicts : plain).incrementAndGet();
                return null;
            });
        }
        runAll(jobs);
        assertThat(plain.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(9);
        assertThat(service.list(u, "/")).hasSize(10);
    }

    @Test
    void theChangeJournalIsGapFreeEvenWithConcurrentCommits() throws Exception {
        String u = user();
        List<Callable<Void>> jobs = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            int k = i;
            jobs.add(() -> { push(u, "/f" + k + ".bin", null, "dev" + (k % 4), random(3_000, 200 + k)); return null; });
        }
        runAll(jobs);
        var all = service.changes(u, 0, 1000, 0);
        assertThat(all.changes()).hasSize(40);
        for (int i = 0; i < 40; i++) assertThat(all.changes().get(i).seq()).isEqualTo(i + 1);
        var page = service.changes(u, 10, 5, 0);
        assertThat(page.changes()).extracting("seq").containsExactly(11L, 12L, 13L, 14L, 15L);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isEqualTo(15);
        var none = service.changes(u, 40, 5, 0);
        assertThat(none.changes()).isEmpty();
        assertThat(none.nextCursor()).isEqualTo(40);
    }

    @Test
    void aLongPollReturnsAsSoonAsSomethingChanges() throws Exception {
        String u = user();
        long cursor = service.changes(u, 0, 10, 0).nextCursor();
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<SyncService.Changes> waiting = pool.submit(() -> service.changes(u, cursor, 10, 10));
            Thread.sleep(600);
            assertThat(waiting.isDone()).isFalse();
            push(u, "/new.txt", null, "pc", random(2_000, 300));
            var got = waiting.get();
            assertThat(got.changes()).hasSize(1);
            assertThat(got.changes().get(0).path()).isEqualTo("/new.txt");
        }
    }

    @Test
    void deleteMoveAndRestore() {
        String u = user();
        byte[] data = random(100_000, 61);
        push(u, "/a.bin", null, "pc", data);
        push(u, "/a.bin", 1, "pc", random(100_000, 62));
        assertThatThrownBy(() -> service.delete(u, "/a.bin", 1, "pc")).extracting("code").isEqualTo("VERSION_CONFLICT");     // the edit wins over a stale delete
        long chunksBefore = store.stats().chunks();
        var moved = service.move(u, "/a.bin", "/b/renamed.bin", 2, "pc");
        assertThat(moved.version()).isEqualTo(1);
        assertThat(store.stats().chunks()).as("a rename moves no data").isEqualTo(chunksBefore);
        assertThat(service.list(u, "/")).extracting("path").containsExactly("/b/renamed.bin");
        assertThatThrownBy(() -> service.info(u, "/a.bin", null)).extracting("code").isEqualTo("FILE_NOT_FOUND");
        var restored = service.restore(u, "/b/renamed.bin", 1, "pc");
        assertThat(restored.version()).isEqualTo(2);
        service.delete(u, "/b/renamed.bin", 2, "pc");
        assertThat(service.list(u, "/")).isEmpty();
        assertThat(service.delete(u, "/b/renamed.bin", 2, "pc").unchanged()).isTrue();                // deleting twice is fine
        var feed = service.changes(u, 0, 100, 0).changes();
        assertThat(feed.get(feed.size() - 1).deleted()).isTrue();
        var back = push(u, "/b/renamed.bin", null, "pc", data);                                       // a deleted path can be created again
        assertThat(back.result().conflict()).isFalse();
        assertThat(back.result().version()).isEqualTo(4);
        assertThat(pull(u, "/b/renamed.bin", null)).isEqualTo(data);
    }

    @Test
    void onlyTheLastFewVersionsAreKeptAndGarbageCollectionFreesUnsharedChunks() {
        String u = user();
        int base = 0;
        List<String> firstChunks = null;
        for (int v = 1; v <= 8; v++) {
            push(u, "/h.bin", v == 1 ? null : v - 1, "pc", random(30_000, 700 + v));
            if (v == 1) firstChunks = service.info(u, "/h.bin", null).version().hashes();
        }
        assertThat(service.versions(u, "/h.bin")).hasSize(5);                                          // keep-versions=5
        assertThatThrownBy(() -> service.info(u, "/h.bin", 1)).extracting("code").isEqualTo("VERSION_NOT_FOUND");
        long before = store.stats().chunks();
        int collected = service.gc(Instant.now().plusSeconds(3600));                                  // pretend the grace period has passed
        assertThat(collected).isGreaterThanOrEqualTo(firstChunks.size());
        assertThat(store.stats().chunks()).isEqualTo(before - collected);
        assertThat(pull(u, "/h.bin", null)).isEqualTo(random(30_000, 708));                           // current content is intact
        assertThat(pull(u, "/h.bin", 4)).isEqualTo(random(30_000, 704));
        assertThat(service.gc(Instant.now().plusSeconds(3600))).as("nothing referenced is ever collected").isZero();
        // a fresh chunk inside the grace period is kept even though nothing references it yet
        service.putChunk(u, SyncService.sha256(random(500, 999)), random(500, 999));
        assertThat(service.gc(Instant.now().minusSeconds(60))).isZero();
    }

    @Test
    void validationAndOwnership() {
        String a = user(), b = user();
        push(a, "/mine.txt", null, "pc", random(1_000, 81));
        assertThatThrownBy(() -> service.info(b, "/mine.txt", null)).extracting("code").isEqualTo("FILE_NOT_FOUND");
        assertThatThrownBy(() -> service.commit(a, "../etc/passwd", null, "pc", List.of())).extracting("code").isEqualTo("INVALID_PATH");
        assertThatThrownBy(() -> service.commit(a, "/x", null, "bad device!", List.of())).extracting("code").isEqualTo("INVALID_DEVICE");
        assertThatThrownBy(() -> service.commit(a, "/x", 3, "pc", List.of())).extracting("code").isEqualTo("FILE_NOT_FOUND");
        var empty = service.commit(a, "/empty.txt", null, "pc", List.of());
        assertThat(empty.size()).isZero();
        assertThat(pull(a, "/empty.txt", null)).isEmpty();
        assertThatThrownBy(() -> service.stats(a)).extracting("code").isEqualTo("NOT_ADMIN");
        assertThat(service.stats("admin").files()).isGreaterThan(0);
        assertThat(service.usage(a)).isEqualTo(1_000);
    }

    private static void runAll(List<Callable<Void>> jobs) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (Future<Void> f : pool.invokeAll(jobs)) f.get();
        }
    }
}
