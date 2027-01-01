package com.jkbootup.metrics.rules;

import com.jkbootup.metrics.model.Labels;
import com.jkbootup.metrics.query.Engine;
import com.jkbootup.metrics.query.Row;
import com.jkbootup.metrics.query.TestStore;
import com.jkbootup.metrics.storage.Head;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RulesTest {
    @TempDir
    Path dir;

    private static AlertRule rule(long forMs, long keepMs) {
        return new AlertRule("Slow", "latency > 1", forMs, keepMs, Map.of("severity", "page"), Map.of("summary", "{{ labels.route }} takes {{ value }} s"));
    }

    private static List<Row> active(String... routes) {
        List<Row> rows = new ArrayList<>();
        for (String r : routes) rows.add(new Row(Labels.of(Labels.NAME, "latency", "route", r), new double[]{1.5}, BitSet.valueOf(new long[]{1})));
        return rows;
    }

    private static String states(AlertRule r) {
        return r.alerts().stream().map(a -> a.labels().get("route") + ":" + a.state()).toList().toString();
    }

    @Test
    void anAlertWaitsBeforeItFires() {
        AlertRule r = rule(30_000, 0);
        r.evaluate(0, active("/a"));
        assertEquals("[/a:PENDING]", states(r));
        r.evaluate(29_999, active("/a"));
        assertEquals("[/a:PENDING]", states(r));
        r.evaluate(30_000, active("/a"));
        assertEquals("[/a:FIRING]", states(r));
        Alert a = r.alerts().getFirst();
        assertEquals("/a takes 1.500 s", a.annotations().get("summary"));
        assertEquals("page", a.labels().get("severity"));
        assertEquals(30_000, a.firedAt());
    }

    @Test
    void aShortSpikeTellsNobodyAndStartsTheClockAgain() {
        AlertRule r = rule(30_000, 0);
        r.evaluate(0, active("/a"));
        r.evaluate(15_000, active());
        assertEquals("[]", states(r));
        r.evaluate(30_000, active("/a"));
        r.evaluate(45_000, active("/a"));
        assertEquals("[/a:PENDING]", states(r));
    }

    @Test
    void aValueThatDancesAroundTheLimitMakesOneAlert() {
        AlertRule r = rule(0, 60_000);
        for (int i = 0; i < 20; i++) {
            r.evaluate(i * 15_000L, i % 2 == 0 ? active("/a") : active());
            assertEquals("[/a:FIRING]", states(r));
        }
        assertEquals(0, r.alerts().getFirst().firedAt());
        r.evaluate(18 * 15_000 + 60_000, active());
        assertEquals("[/a:RESOLVED]", states(r));
    }

    @Test
    void anAlertThatIsOverIsKeptForAWhileAndMayComeBack() {
        AlertRule r = rule(0, 0);
        r.evaluate(0, active("/a", "/b"));
        r.evaluate(1000, active("/b"));
        assertEquals("[/a:RESOLVED, /b:FIRING]", states(r));
        r.evaluate(2000, active("/a", "/b"));
        assertEquals("[/a:FIRING, /b:FIRING]", states(r));
        r.evaluate(3000, active("/b"));
        r.evaluate(3000 + AlertRule.KEEP_RESOLVED_MS, active("/b"));
        assertEquals("[/b:FIRING]", states(r));
    }

    @Test
    void recordingRulesWriteSeriesAndAlertsSurviveARestart() throws Exception {
        try (TestStore s = new TestStore(dir)) {
            s.load("errors{i=\"1\"}", "0 10 20 30 40 50 60").load("errors{i=\"2\"}", "0 10 20 30 40 50 60");
            Engine e = new Engine(s.db, 1000, 1000);
            RuleEngine.Recording rec = new RuleEngine.Recording("job:errors:rate1m", "sum(rate(errors[1m]))");
            AlertRule byName = new AlertRule("Errors", "job:errors:rate1m > 0.5", 30_000, 0, Map.of(), Map.of());
            RuleEngine before = new RuleEngine(s.db, e, List.of(rec), List.of(byName));
            before.evaluate(30_000);
            before.evaluate(40_000);
            assertEquals(Alert.State.PENDING, before.alerts().getFirst().state());
            // Two counters grew by 40 each within a window of 60 s; a counter is not stretched back beyond its zero.
            assertEquals(80 / 60.0, ((com.jkbootup.metrics.query.Value.Vector) e.instant("job:errors:rate1m", 40_000).value()).rows().getFirst().values()[0], 0.01);

            AlertRule again = new AlertRule("Errors", "job:errors:rate1m > 0.5", 30_000, 0, Map.of(), Map.of());
            RuleEngine after = new RuleEngine(s.db, e, List.of(new RuleEngine.Recording("job:errors:rate1m", "sum(rate(errors[1m]))")), List.of(again));
            after.restore(50_000);
            after.evaluate(60_000);
            assertEquals(Alert.State.FIRING, after.alerts().getFirst().state(), "30 s have passed since the first sign, restart or not");
            assertEquals(30_000, after.alerts().getFirst().activeSince());
        }
    }

    @Test
    void aRuleThatCannotBeEvaluatedKeepsItsAlerts() throws Exception {
        try (TestStore s = new TestStore(dir)) {
            s.load("a", "1");
            AlertRule r = new AlertRule("A", "a > 0", 0, 0, Map.of(), Map.of());
            RuleEngine ok = new RuleEngine(s.db, new Engine(s.db, 1000, 1000), List.of(), List.of(r));
            ok.evaluate(1000);
            RuleEngine broken = new RuleEngine(s.db, new Engine(s.db, 0, 1000), List.of(), List.of(r));
            broken.evaluate(2000);
            assertTrue(broken.errors().containsKey("A"));
            assertEquals(Alert.State.FIRING, r.alerts().getFirst().state());
        }
    }

    @Test
    void theSenderRepeatsUntilItIsHeardAndThenOnlyNowAndAgain() throws Exception {
        List<String> got = new ArrayList<>();
        int[] status = {503};
        HttpServer router = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 5);
        router.createContext("/", x -> {
            try (x) {
                String body = new String(x.getRequestBody().readAllBytes());
                if (status[0] == 200) got.add(body);
                x.sendResponseHeaders(status[0], -1);
            }
        });
        router.start();
        try {
            AlertSender sender = new AlertSender(List.of("http://127.0.0.1:" + router.getAddress().getPort() + "/"), 60_000, Map.of("replica", "a"));
            AlertRule r = rule(0, 0);
            r.evaluate(0, active("/a"));
            assertEquals(1, sender.send(r.alerts(), 0));
            status[0] = 200;
            assertEquals(0, sender.send(r.alerts(), 5_000));
            sender.send(r.alerts(), 10_000);
            assertEquals(1, got.size(), "nothing new, nothing said");
            sender.send(r.alerts(), 65_000);
            assertEquals(2, got.size(), "said again, or the router would think that we are dead");
            r.evaluate(70_000, active());
            sender.send(r.alerts(), 70_000);
            sender.send(r.alerts(), 80_000);
            assertEquals(3, got.size());
            assertTrue(got.getLast().contains("\"endsAt\":\"1970-01-01T00:01:10Z\""), got.getLast());
            assertTrue(got.getLast().contains("\"replica\":\"a\""));
        } finally {
            router.stop(0);
        }
    }

    @Test
    void aBatchCanHoldASeriesTwice() throws Exception {
        try (TestStore s = new TestStore(dir)) {
            Head.Batch b = new Head.Batch().add(Labels.of("a", "1"), 5, 1).add(Labels.of("a", "1"), 5, 2);
            s.db.append(b);
            assertEquals(1, b.count(Head.Outcome.STORED));
        }
    }
}
