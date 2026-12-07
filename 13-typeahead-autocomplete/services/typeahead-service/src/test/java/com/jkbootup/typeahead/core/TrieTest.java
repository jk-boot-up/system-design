package com.jkbootup.typeahead.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TrieTest {
    static List<Trie.Hit> brute(List<Trie.Entry> all, String prefix, int limit) {
        return all.stream().filter(e -> e.text().startsWith(prefix))
                .sorted(Comparator.comparingDouble((Trie.Entry e) -> -e.score()).thenComparingInt(e -> e.text().length()).thenComparing(Trie.Entry::text))
                .limit(limit).map(e -> new Trie.Hit(e.text(), e.score())).toList();
    }

    static List<Trie.Entry> corpus(int n, long seed, String alphabet, int maxLen) {
        Random r = new Random(seed);
        Set<String> seen = new HashSet<>();
        List<Trie.Entry> out = new ArrayList<>();
        while (out.size() < n) {
            int len = 1 + r.nextInt(maxLen);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < len; i++) sb.append(alphabet.charAt(r.nextInt(alphabet.length())));
            String s = sb.toString();
            if (seen.add(s)) out.add(new Trie.Entry(s, r.nextInt(20)));          // few distinct scores: lots of ties
        }
        return out;
    }

    @Test
    void everyPrefixAnswersExactlyLikeABruteForceScan() {
        for (int k : new int[] {1, 3, 10}) {
            for (long seed = 1; seed <= 3; seed++) {
                List<Trie.Entry> all = corpus(1500, seed, "abc d", 9);          // a tiny alphabet: deep sharing, edge splits, many mid-edge prefixes
                Trie trie = Trie.build(all, k);
                assertThat(trie.size()).isEqualTo(all.size());
                Set<String> prefixes = new HashSet<>(List.of("", "z", "abcabcabcabc", " "));
                for (Trie.Entry e : all) for (int i = 0; i <= e.text().length(); i++) prefixes.add(e.text().substring(0, i));
                Random r = new Random(seed);
                for (int i = 0; i < 300; i++) prefixes.add("" + "abc d".charAt(r.nextInt(5)) + "abc d".charAt(r.nextInt(5)) + "abc d".charAt(r.nextInt(5)));
                for (String p : prefixes) {
                    for (int limit : new int[] {1, k, k + 5}) {
                        assertThat(trie.suggest(p, limit)).as("k=%d seed=%d prefix='%s' limit=%d", k, seed, p, limit).isEqualTo(brute(all, p, Math.min(limit, k)));
                    }
                }
            }
        }
    }

    @Test
    void realisticWordsRankByScoreThenLengthThenAlphabet() {
        Trie t = Trie.build(List.of(new Trie.Entry("new york", 90), new Trie.Entry("new york times", 70), new Trie.Entry("newark", 40), new Trie.Entry("new zealand", 70),
                new Trie.Entry("netflix", 120), new Trie.Entry("net worth", 30), new Trie.Entry("nest", 10)), 3);
        assertThat(t.suggest("ne", 10)).extracting(Trie.Hit::text).containsExactly("netflix", "new york", "new zealand");
        assertThat(t.suggest("new ", 10)).extracting(Trie.Hit::text).containsExactly("new york", "new zealand", "new york times");   // 70 ties: shorter "new zealand"(11) before "new york times"(14)
        assertThat(t.suggest("new z", 2)).extracting(Trie.Hit::text).containsExactly("new zealand");
        assertThat(t.suggest("new york t", 5)).extracting(Trie.Hit::text).containsExactly("new york times");
        assertThat(t.suggest("newa", 5)).extracting(Trie.Hit::text).containsExactly("newark");
        assertThat(t.suggest("x", 5)).isEmpty();
        assertThat(t.suggest("new yorkk", 5)).isEmpty();
        assertThat(t.suggest("", 2)).extracting(Trie.Hit::text).containsExactly("netflix", "new york");
        assertThat(t.suggest("ne", 0)).isEmpty();
    }

    @Test
    void anEmptyTrieAnswersNothingAndDuplicatesKeepTheBestScore() {
        assertThat(Trie.build(List.of(), 5).suggest("a", 5)).isEmpty();
        assertThat(Trie.build(List.of(), 5).suggest("", 5)).isEmpty();
        Trie t = Trie.build(List.of(new Trie.Entry("a", 1), new Trie.Entry("a", 9), new Trie.Entry("ab", 5)), 5);
        assertThat(t.size()).isEqualTo(2);
        assertThat(t.suggest("a", 5)).containsExactly(new Trie.Hit("a", 9), new Trie.Hit("ab", 5));
    }

    @Test
    void threeHundredThousandQueriesBuildAndAnswerQuickly() {
        List<Trie.Entry> all = corpus(300_000, 9, "abcdefghijklmnopqrstuvwxyz ", 14);
        long t0 = System.nanoTime();
        Trie t = Trie.build(all, 10);
        long build = (System.nanoTime() - t0) / 1_000_000;
        long t1 = System.nanoTime();
        int hits = 0;
        for (int i = 0; i < 200_000; i++) hits += t.suggest(all.get(i % all.size()).text().substring(0, Math.min(2, all.get(i % all.size()).text().length())), 10).size();
        double perLookupUs = (System.nanoTime() - t1) / 1000.0 / 200_000;
        System.out.printf("300k queries: build %d ms, lookup %.2f us%n", build, perLookupUs);
        assertThat(hits).isGreaterThan(0);
        assertThat(perLookupUs).as("a lookup is a pointer walk, not a scan").isLessThan(50.0);
    }

    @Test
    void textIsNormalisedToOneSpelling() {
        assertThat(QueryText.query("  New   YORK\t", 100)).contains("new york");
        assertThat(QueryText.query("Ｎｅｗ", 100)).contains("new");                   // full-width letters fold to plain ones (NFKC)
        assertThat(QueryText.query("   ", 100)).isEmpty();
        assertThat(QueryText.query("!!!", 100)).isEmpty();
        assertThat(QueryText.query("x".repeat(101), 100)).isEmpty();
        assertThat(QueryText.query("a\u0000b", 100)).contains("a b");
        assertThat(QueryText.prefix("New ", 100)).contains("new ");                  // the trailing space is meaningful while typing
        assertThat(QueryText.prefix("  ne", 100)).contains("ne");
        assertThat(QueryText.prefix(null, 100)).contains("");
        assertThat(QueryText.prefix("x".repeat(101), 100)).isEmpty();
    }
}
