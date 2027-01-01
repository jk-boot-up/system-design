package com.jkbootup.objects.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class ListerTest {
    private final AtomicInteger read = new AtomicInteger();

    private Function<Lister.Range, List<String>> source(TreeSet<String> keys) {
        return r -> {
            var tail = keys.tailSet(r.from(), r.inclusive());
            var page = tail.stream().takeWhile(k -> r.before() == null || Lister.compare(k, r.before()) < 0).limit(r.limit()).toList();
            read.addAndGet(page.size());
            return page;
        };
    }

    private static TreeSet<String> set(String... keys) { var s = new TreeSet<String>(Lister::compare); s.addAll(List.of(keys)); return s; }

    @Test
    void showsFoldersLikeAFileBrowser() {
        var keys = set("a.txt", "photos/1.jpg", "photos/2.jpg", "photos/old/3.jpg", "z.txt");
        var top = Lister.list("", "/", null, 10, source(keys), k -> k);
        assertThat(top.items()).containsExactly("a.txt", "z.txt");
        assertThat(top.commonPrefixes()).containsExactly("photos/");
        var inside = Lister.list("photos/", "/", null, 10, source(keys), k -> k);
        assertThat(inside.items()).containsExactly("photos/1.jpg", "photos/2.jpg");
        assertThat(inside.commonPrefixes()).containsExactly("photos/old/");
    }

    @Test
    void jumpsOverAFolderInsteadOfReadingIt() {
        var keys = set("zz");
        for (int f = 0; f < 5; f++) for (int i = 0; i < 20_000; i++) keys.add("folder" + f + "/" + i);
        var r = Lister.list("", "/", null, 100, source(keys), k -> k);
        assertThat(r.commonPrefixes()).hasSize(5);
        assertThat(r.items()).containsExactly("zz");
        assertThat(read.get()).isLessThan(700);
    }

    /** Pages of every size, put together, give the same answer as a plain scan of all keys. */
    @Test
    void pagesPutTogetherGiveTheWholeListing() {
        Random r = new Random(7);
        String[] parts = {"a", "b", "/", "é", "0", "~", "\uD83D\uDE00", "\uFFFD"};
        for (int round = 0; round < 200; round++) {
            var keys = set();
            for (int i = 0; i < 60; i++) { StringBuilder b = new StringBuilder(); for (int j = 0; j <= r.nextInt(6); j++) b.append(parts[r.nextInt(parts.length)]); keys.add(b.toString()); }
            String prefix = r.nextBoolean() ? "" : parts[r.nextInt(3)], delimiter = r.nextBoolean() ? "/" : null;
            var expected = new LinkedHashSet<String>();
            for (String k : keys) {
                if (!k.startsWith(prefix)) continue;
                int cut = delimiter == null ? -1 : k.indexOf(delimiter, prefix.length());
                expected.add(cut < 0 ? k : k.substring(0, cut + 1));
            }
            List<String> got = new ArrayList<>();
            String after = null;
            int limit = 1 + r.nextInt(5);
            do {
                var page = Lister.list(prefix, delimiter, after, limit, source(keys), k -> k);
                var both = new TreeSet<String>(Lister::compare);
                both.addAll(page.items());
                both.addAll(page.commonPrefixes());
                assertThat(both.size()).isLessThanOrEqualTo(limit);
                got.addAll(both);
                after = page.next();
            } while (after != null);
            assertThat(got).containsExactlyElementsOf(expected);
        }
    }

    @Test
    void theSuccessorEndsAPrefixExactly() {
        assertThat(Lister.successor("photos/")).isEqualTo("photos0");
        assertThat(Lister.successor("a\uD7FF")).isEqualTo("a\uE000");
        assertThat(Lister.successor("a" + Character.toString(Character.MAX_CODE_POINT))).isEqualTo("b");
        assertThat(Lister.successor(Character.toString(Character.MAX_CODE_POINT))).isNull();
    }
}
