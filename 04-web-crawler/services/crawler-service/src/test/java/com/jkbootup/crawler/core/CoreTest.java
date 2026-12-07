package com.jkbootup.crawler.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class CoreTest {
    // ---- Bloom filter
    @Test
    void bloomHasNoFalseNegativesAndAboutTheConfiguredFalsePositiveRate() {
        var bloom = new BloomFilter(100_000, 0.01);
        int reportedSeen = 0;
        for (int i = 0; i < 100_000; i++) if (!bloom.add("https://a.example/page/" + i)) reportedSeen++;
        assertThat(reportedSeen).isLessThan(2_000);                             // the same false-positive rate applies while filling
        for (int i = 0; i < 100_000; i++) assertThat(bloom.mightContain("https://a.example/page/" + i)).isTrue();
        int falsePositives = 0;
        for (int i = 0; i < 100_000; i++) if (bloom.mightContain("https://b.example/other/" + i)) falsePositives++;
        assertThat(falsePositives).isLessThan(2_000);                           // 1 % configured: allow 2 %
        assertThat(bloom.sizeBytes()).isLessThan(150_000);                      // about 120 KB for 100k URLs
    }

    @Test
    void addingTwiceReportsNotNew() {
        var bloom = new BloomFilter(1000, 0.01);
        assertThat(bloom.add("x")).isTrue();
        assertThat(bloom.add("x")).isFalse();
    }

    // ---- URL normaliser
    private static String n(String base, String link) { return UrlNormalizer.normalize(base, link).orElse(null); }

    @Test
    void differentSpellingsOfOneUrlNormaliseTheSame() {
        String canonical = "http://example.com/a/b?x=1&y=2";
        assertThat(n(null, "HTTP://Example.COM:80/a/./c/../b?y=2&x=1#section")).isEqualTo(canonical);
        assertThat(n("http://example.com/a/", "b?x=1&y=2")).isEqualTo(canonical);
        assertThat(n("http://example.com/z", "/a/b?utm_source=news&y=2&x=1")).isEqualTo(canonical);
        assertThat(n(null, "https://example.com:443")).isEqualTo("https://example.com/");
        assertThat(n(null, "http://example.com:8080/x")).isEqualTo("http://example.com:8080/x");
        assertThat(n(null, "http://bücher.example/")).isEqualTo("http://xn--bcher-kva.example/");
    }

    @Test
    void nonWebAndBrokenLinksAreRejected() {
        for (String bad : new String[] {"mailto:a@b.c", "javascript:void(0)", "ftp://x/y", "", "   ", "http://", "http://exa mple.com", "tel:123"}) {
            assertThat(UrlNormalizer.normalize("http://example.com/", bad)).as(bad).isEmpty();
        }
        assertThat(UrlNormalizer.normalize("http://example.com/" + "a".repeat(3000))).isEmpty();
    }

    // ---- robots.txt
    private static final String ROBOTS = """
            User-agent: *
            Disallow: /private/
            Allow: /private/public.html
            Disallow: /*.pdf$
            Crawl-delay: 2

            User-agent: jkbot
            Disallow: /nobots/
            """;

    @Test
    void robotsLongestMatchWinsAndAllowBeatsDisallowOnTie() {
        var r = RobotsRules.parse(ROBOTS.replace("User-agent: jkbot", "User-agent: other"), "jkbot");
        assertThat(r.isAllowed("/index.html")).isTrue();
        assertThat(r.isAllowed("/private/secret.html")).isFalse();
        assertThat(r.isAllowed("/private/public.html")).isTrue();       // longer Allow beats shorter Disallow
        assertThat(r.isAllowed("/docs/file.pdf")).isFalse();            // wildcard + end anchor
        assertThat(r.isAllowed("/docs/file.pdf?x=1")).isTrue();         // $ means the path must end there
        assertThat(r.crawlDelay()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void aSpecificGroupReplacesTheWildcardGroup() {
        var r = RobotsRules.parse(ROBOTS, "JKBot/1.0");
        assertThat(r.isAllowed("/private/secret.html")).isTrue();       // the * rules do not apply to us
        assertThat(r.isAllowed("/nobots/x")).isFalse();
        assertThat(r.crawlDelay()).isEqualTo(Duration.ZERO);
    }

    @Test
    void robotsEdgeCases() {
        assertThat(RobotsRules.parse("User-agent: *\nDisallow:\n", "x").isAllowed("/anything")).isTrue();     // empty Disallow
        assertThat(RobotsRules.parse("User-agent: *\nDisallow: /\n# comment\n", "x").isAllowed("/a")).isFalse();
        assertThat(RobotsRules.parse("garbage ~~ no colon\n\u0000\n", "x").isAllowed("/a")).isTrue();
        assertThat(RobotsRules.parse("User-agent: a\nUser-agent: x\nDisallow: /g/\n", "x").isAllowed("/g/1")).isFalse();   // grouped agents
        assertThat(RobotsRules.allowAll().isAllowed("/x")).isTrue();
        assertThat(RobotsRules.disallowAll().isAllowed("/x")).isFalse();
    }

    // ---- frontier
    static final class TestClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-06T10:00:00Z"));
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId z) { return this; }
        public Instant instant() { return now.get(); }
        void advance(Duration d) { now.updateAndGet(i -> i.plus(d)); }
    }

    private Frontier frontier(TestClock c) {
        return new Frontier(c, new BloomFilter(10_000, 0.001), Duration.ofSeconds(1), 100);
    }

    @Test
    void aHostIsNeverHandedOutTwiceWithinItsDelay() {
        var clock = new TestClock();
        var f = frontier(clock);
        f.offer("http://a.example/1", 0);
        f.offer("http://a.example/2", 0);
        f.offer("http://b.example/1", 0);

        var first = f.next().orElseThrow();
        var second = f.next().orElseThrow();
        assertThat(Set.of(first.host(), second.host())).containsExactlyInAnyOrder("a.example", "b.example");
        assertThat(f.next()).isEmpty();                                   // a.example is leased, b.example is leased

        f.done("a.example", Duration.ZERO);
        assertThat(f.next()).isEmpty();                                   // delay of 1 s has not passed
        assertThat(f.untilNextReady()).contains(Duration.ofSeconds(1));
        clock.advance(Duration.ofMillis(999));
        assertThat(f.next()).isEmpty();
        clock.advance(Duration.ofMillis(1));
        assertThat(f.next().orElseThrow().url()).isEqualTo("http://a.example/2");
    }

    @Test
    void theRobotsCrawlDelayOverridesTheDefaultWhenLarger() {
        var clock = new TestClock();
        var f = frontier(clock);
        f.offer("http://a.example/1", 0);
        f.offer("http://a.example/2", 0);
        f.next();
        f.done("a.example", Duration.ofSeconds(5));
        clock.advance(Duration.ofSeconds(4));
        assertThat(f.next()).isEmpty();
        clock.advance(Duration.ofSeconds(1));
        assertThat(f.next()).isPresent();
    }

    @Test
    void duplicatesAreDroppedAndHostQueuesAreBounded() {
        var f = new Frontier(new TestClock(), new BloomFilter(10_000, 0.001), Duration.ZERO, 3);
        assertThat(f.offer("http://a.example/1", 0)).isTrue();
        assertThat(f.offer("http://a.example/1", 1)).isFalse();           // seen
        assertThat(f.offer("http://a.example/2", 0)).isTrue();
        assertThat(f.offer("http://a.example/3", 0)).isTrue();
        assertThat(f.offer("http://a.example/4", 0)).isFalse();           // trap guard: 3 per host queued
        assertThat(f.offer("http://b.example/1", 0)).isTrue();
        assertThat(f.size()).isEqualTo(4);
    }

    @Test
    void breadthFirstWithinAHostAndNothingIsLostOrRepeated() {
        var clock = new TestClock();
        var f = new Frontier(clock, new BloomFilter(10_000, 0.001), Duration.ZERO, 1000);
        for (int i = 0; i < 50; i++) f.offer("http://a.example/" + i, i / 10);
        var order = new java.util.ArrayList<Integer>();
        var urls = new HashSet<String>();
        while (f.size() > 0) {
            var t = f.next().orElseThrow();
            order.add(t.depth());
            assertThat(urls.add(t.url())).isTrue();
            f.done(t.host(), Duration.ZERO);
        }
        assertThat(urls).hasSize(50);
        assertThat(order).isSorted();                                     // FIFO preserves discovery (breadth-first) order
        assertThat(f.inFlight()).isZero();
    }
}
