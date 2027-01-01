package com.jkbootup.metrics.scrape;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.model.Matcher;
import com.jkbootup.metrics.model.Points;
import com.jkbootup.metrics.model.Stale;
import com.jkbootup.metrics.storage.StoreOptions;
import com.jkbootup.metrics.storage.Tsdb;
import com.jkbootup.metrics.storage.Want;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScraperTest {
    @TempDir
    Path dir;
    private Tsdb db;
    private Scraper scraper;
    private HttpServer server;
    private volatile String text = "";
    private volatile int status = 200;
    private volatile long delayMs;

    @BeforeEach
    void start() throws IOException {
        db = new Tsdb(dir, StoreOptions.defaults(), Clock.systemUTC());
        scraper = new Scraper(db, Clock.systemUTC(), ms -> { });
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 10);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/metrics", x -> {
            try (x) {
                Thread.sleep(delayMs);
                byte[] b = text.getBytes();
                x.sendResponseHeaders(status, b.length == 0 ? -1 : b.length);
                x.getResponseBody().write(b);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
    }

    @AfterEach
    void stop() throws IOException {
        scraper.close();
        server.stop(0);
        db.close();
    }

    private Target target(int sampleLimit) {
        String address = "127.0.0.1:" + server.getAddress().getPort();
        return new Target(new TargetGroup("shop", List.of(address), Map.of("env", "test"), 1000, 300, sampleLimit), address);
    }

    private TreeMap<Labels, Points> stored(String metric) {
        return db.select(List.of(Matcher.eq(Labels.NAME, metric)), 0, 1_000_000, Want.VALUES, 0, 1000);
    }

    @Test
    void samplesGetTheLabelsOfTheirTarget() {
        text = "# TYPE a counter\na{x=\"1\",job=\"liar\"} 5\nb 2.5\n";
        scraper.scrapeOnce(target(0), 1000);
        Labels a = stored("a").firstKey();
        assertEquals("shop", a.get("job"));
        assertEquals("liar", a.get("exported_job"));
        assertEquals("test", a.get("env"));
        assertEquals("[1000=1.0]", stored("up").firstEntry().getValue().toString());
        assertEquals("[1000=2.0]", stored("scrape_samples_scraped").firstEntry().getValue().toString());
    }

    @Test
    void aSeriesThatIsGoneIsEndedAndTheOthersGoOn() {
        Target t = target(0);
        text = "a 1\nb 1\n";
        scraper.scrapeOnce(t, 1000);
        text = "a 2\n";
        scraper.scrapeOnce(t, 2000);
        scraper.scrapeOnce(t, 3000);
        assertEquals("[1000=1.0 2000=2.0 3000=2.0]", stored("a").firstEntry().getValue().toString());
        Points b = stored("b").firstEntry().getValue();
        assertEquals(2, b.size(), "one marker, not one per scrape");
        assertTrue(Stale.is(b.value(1)));
    }

    @Test
    void aFailingTargetIsReportedDownAndItsSeriesEnd() {
        Target t = target(0);
        text = "a 1\n";
        scraper.scrapeOnce(t, 1000);
        status = 500;
        scraper.scrapeOnce(t, 2000);
        assertEquals("[1000=1.0 2000=0.0]", stored("up").firstEntry().getValue().toString());
        assertTrue(Stale.is(stored("a").firstEntry().getValue().value(1)));
        status = 200;
        scraper.scrapeOnce(t, 3000);
        assertEquals(1.0, stored("a").firstEntry().getValue().value(2));
        assertEquals("up", t.health);
    }

    @Test
    void aHangingTargetIsGivenUpAtTheDeadline() {
        delayMs = 5000;
        long start = System.nanoTime();
        Target t = target(0);
        scraper.scrapeOnce(t, 1000);
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2000);
        assertEquals("down", t.health);
        assertEquals("[1000=0.0]", stored("up").firstEntry().getValue().toString());
    }

    @Test
    void anExplosionOfLabelsIsRefusedAsAWhole() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 50; i++) b.append("logins{user=\"").append(i).append("\"} 1\n");
        text = b.toString();
        Target t = target(20);
        scraper.scrapeOnce(t, 1000);
        assertTrue(stored("logins").isEmpty());
        assertTrue(t.error.contains("limit"), t.error);
        assertEquals("[1000=0.0]", stored("up").firstEntry().getValue().toString());
    }

    @Test
    void brokenTextStoresNothingOfIt() {
        text = "a 1\nb{x=\"1\" 2\n";
        Target t = target(0);
        scraper.scrapeOnce(t, 1000);
        assertTrue(stored("a").isEmpty());
        assertTrue(t.error.contains("line 2"), t.error);
    }

    @Test
    void targetsAreScrapedOnTheirScheduleAndEndedWhenTheyLeave() throws Exception {
        text = "a 1\n";
        String address = "127.0.0.1:" + server.getAddress().getPort();
        scraper.apply(List.of(new TargetGroup("shop", List.of(address), Map.of(), 200, 150, 0)));
        Thread.sleep(1300);
        scraper.apply(List.of());
        Thread.sleep(300);
        Points p = db.select(List.of(Matcher.eq(Labels.NAME, "a")), 0, Long.MAX_VALUE / 2, Want.VALUES, 0, 1000).firstEntry().getValue();
        assertTrue(p.size() >= 4, "scrapes: " + p.size());
        assertTrue(Stale.is(p.value(p.size() - 1)));
        assertTrue(scraper.targets().isEmpty());
    }

    @Test
    void aSmallDelayIsRoundedToThePlanAndALargeOneIsNot() {
        assertEquals(10_000, Scraper.timestamp(10_000, 10_040, 5000));
        assertEquals(10_400, Scraper.timestamp(10_000, 10_400, 5000));
    }

    @Test
    void theTextFormatIsRead() {
        TreeMap<String, String> seen = new TreeMap<>();
        int n = ExpositionParser.parse("\n# HELP x y\n x{a=\"b } \\\" c\"}  +Inf 123 \r\ny\t-1e3\nz NaN", (s, v, t) -> seen.put(s, v + "@" + t));
        assertEquals(3, n);
        assertEquals("Infinity@123", seen.get("x{a=\"b } \\\" c\"}"));
        assertEquals("-1000.0@" + Long.MIN_VALUE, seen.get("y"));
        assertEquals("b } \" c", ExpositionParser.labels("x{a=\"b } \\\" c\",}").get("a"));
        assertEquals(1, ExpositionParser.labels("x{}").size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1x 2", "x{a=b} 1", "x{a=\"1\",a=\"2\"} 1", "x{1a=\"1\"} 1", "x-y 1"})
    void badNamesAndLabelsAreRefused(String line) {
        assertThrows(ExpositionParser.BadExposition.class, () -> ExpositionParser.parse(line, (s, v, t) -> ExpositionParser.labels(s)));
    }

    @Test
    void aRangeInAnAddressMakesManyTargets() {
        assertEquals(List.of("h:1/fleet/8/metrics", "h:1/fleet/9/metrics", "h:1/fleet/10/metrics"), TargetGroup.expand("h:1/fleet/{8..10}/metrics"));
        assertThrows(IllegalArgumentException.class, () -> new TargetGroup("j", List.of("h:1"), Map.of(), 1000, 2000, 0));
        assertFalse(TargetGroup.expand("h:1").isEmpty());
    }
}
