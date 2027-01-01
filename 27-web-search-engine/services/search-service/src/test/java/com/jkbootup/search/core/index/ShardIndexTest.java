package com.jkbootup.search.core.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jkbootup.search.core.query.CollectionStats;
import com.jkbootup.search.core.query.QueryParser;
import com.jkbootup.search.core.query.SearchResult;
import com.jkbootup.search.core.query.ShardSearcher;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(120)
class ShardIndexTest {
    private static long count(ShardIndex index, String query) { return search(index, query).matched(); }

    private static SearchResult search(ShardIndex index, String text) {
        Snapshot s = index.snapshot();
        var q = QueryParser.parse(text, QueryParser.Mode.ALL);
        return new ShardSearcher(s).search(q, 10, CollectionStats.of(s, q.scored()), () -> false);
    }

    @Test void aChangeIsInvisibleUntilTheRefreshAndThenReplacesTheOldPage() {
        ShardIndex index = ShardIndex.inMemory();
        index.put(Pages.page("a", "old wick"), 1);
        assertThat(count(index, "wick")).isZero();
        index.refresh();
        assertThat(count(index, "old")).isEqualTo(1);
        index.put(Pages.page("a", "new wick"), 2);
        assertThat(count(index, "old")).isEqualTo(1);
        index.refresh();
        assertThat(count(index, "old")).isZero();
        assertThat(count(index, "wick")).isEqualTo(1);
    }

    @Test void readingTheLogTwiceDoesNoHarm() {
        ShardIndex index = ShardIndex.inMemory();
        index.put(Pages.page("a", "new"), 5);
        index.put(Pages.page("a", "old"), 4);
        index.put(Pages.page("a", "new"), 5);
        index.refresh();
        assertThat(count(index, "new")).isEqualTo(1);
        assertThat(count(index, "old")).isZero();
    }

    @Test void aDeletedPageIsGoneAlsoWhenItWasStillInTheBuffer() {
        ShardIndex index = ShardIndex.inMemory();
        PageDoc a = Pages.page("a", "wick"), b = Pages.page("b", "wick");
        index.put(a, 1); index.refresh();
        index.put(b, 2); index.delete(b.pageId(), 3); index.delete(a.pageId(), 4); index.refresh();
        assertThat(count(index, "wick")).isZero();
        assertThat(index.page(a.pageId())).isEmpty();
        assertThat(index.snapshot().parts()).isEmpty();
    }

    @Test void aRunningSearchKeepsItsSnapshot() {
        ShardIndex index = ShardIndex.inMemory();
        PageDoc a = Pages.page("a", "wick");
        index.put(a, 1); index.refresh();
        Snapshot before = index.snapshot();
        index.delete(a.pageId(), 2); index.refresh();
        assertThat(before.livePages()).isEqualTo(1);
        assertThat(index.snapshot().livePages()).isZero();
    }

    @Test void mergingKeepsAnswersAndBoundsTheNumberOfSegments() {
        List<PageDoc> docs = Pages.generated(3000);
        ShardIndex index = Pages.index(docs, 50);
        assertThat(index.snapshot().parts()).hasSize(60);
        SearchResult before = search(index, "lantern wick");
        while (index.mergeOnce()) { }
        assertThat(index.snapshot().parts().size()).isLessThanOrEqualTo(15);
        assertThat(search(index, "lantern wick").hits()).isEqualTo(before.hits());
    }

    @Test void everyPageIsSeenExactlyOnceWhileUpdatesAndMergesRun() throws Exception {
        int pages = 300;
        ShardIndex index = ShardIndex.inMemory();
        long seq = 0;
        for (int i = 0; i < pages; i++) index.put(Pages.page("p" + i, "common version0"), ++seq);
        index.refresh();
        AtomicBoolean stop = new AtomicBoolean();
        AtomicReference<String> wrong = new AtomicReference<>();
        Runnable reader = () -> { while (!stop.get()) { long n = count(index, "common"); if (n != pages) { wrong.compareAndSet(null, "saw " + n); return; } } };
        Thread r1 = Thread.ofPlatform().start(reader), r2 = Thread.ofPlatform().start(reader);
        Thread merger = Thread.ofPlatform().start(() -> { while (!stop.get()) index.mergeOnce(); });
        SplittableRandom random = new SplittableRandom(11);
        for (int round = 1; round <= 400; round++) {
            for (int i = 0; i < 20; i++) index.put(Pages.page("p" + random.nextInt(pages), "common version" + round), ++seq);
            index.refresh();
        }
        stop.set(true);
        r1.join(); r2.join(); merger.join();
        assertThat(wrong.get()).isNull();
        assertThat(count(index, "common")).isEqualTo(pages);
        assertThat(index.snapshot().parts().size()).isLessThan(100);
    }

    // ---------- on disk ----------

    private static ShardIndex open(Path dir) { return ShardIndex.open(new CommitStore(dir), MergePolicy.standard()); }

    @Test void aCommitSurvivesAndRemembersHowFarTheLogWasRead(@TempDir Path dir) {
        ShardIndex index = open(dir);
        PageDoc a = Pages.page("a", "wick");
        index.put(a, 1); index.refresh();
        index.put(Pages.page("b", "wick glass"), 2); index.delete(a.pageId(), 3); index.commit();
        index.put(Pages.page("c", "wick"), 4); index.refresh();   // searchable, never committed
        ShardIndex again = open(dir);
        assertThat(again.sequence()).isEqualTo(3);
        assertThat(count(again, "wick")).isEqualTo(1);
        again.put(Pages.page("c", "wick"), 4); again.refresh();   // the log sends it once more
        assertThat(count(again, "wick")).isEqualTo(2);
    }

    @Test void aCrashBeforeTheRenameLeavesTheOldCommit(@TempDir Path dir) throws IOException {
        CommitStore store = new CommitStore(dir);
        ShardIndex index = ShardIndex.open(store, MergePolicy.standard());
        index.put(Pages.page("a", "wick"), 1); index.commit();
        store.beforeRename = () -> { throw new IllegalStateException("power cut"); };
        index.put(Pages.page("b", "wick"), 2);
        assertThatThrownBy(index::commit).hasMessage("power cut");
        ShardIndex again = open(dir);
        assertThat(again.sequence()).isEqualTo(1);
        assertThat(count(again, "wick")).isEqualTo(1);
        try (var files = Files.list(dir)) { assertThat(files.filter(p -> p.getFileName().toString().startsWith("segment-"))).hasSize(1); }
        again.put(Pages.page("b", "wick"), 2); again.commit();
        assertThat(count(open(dir), "wick")).isEqualTo(2);
    }

    @Test void aDamagedFileMeansStartingEmptyNotAnsweringWrongly(@TempDir Path dir) throws IOException {
        ShardIndex index = open(dir);
        index.put(Pages.page("a", "wick glass flame"), 1); index.commit();
        Path file;
        try (var files = Files.list(dir)) { file = files.filter(p -> p.getFileName().toString().startsWith("segment-")).findFirst().orElseThrow(); }
        byte[] b = Files.readAllBytes(file);
        b[b.length / 2] ^= 4;
        Files.write(file, b);
        ShardIndex again = open(dir);
        assertThat(again.sequence()).isZero();
        assertThat(again.snapshot().parts()).isEmpty();
    }

    @Test void filesOfMergedSegmentsAreRemovedAtTheNextCommit(@TempDir Path dir) throws IOException {
        ShardIndex index = open(dir);
        for (int i = 0; i < 6; i++) { index.put(Pages.page("p" + i, "wick"), i + 1); index.commit(); }
        assertThat(index.mergeOnce()).isTrue();
        index.commit();
        try (var files = Files.list(dir)) { assertThat(files.filter(p -> p.getFileName().toString().startsWith("segment-"))).hasSize(1); }
        assertThat(count(open(dir), "wick")).isEqualTo(6);
    }
}
