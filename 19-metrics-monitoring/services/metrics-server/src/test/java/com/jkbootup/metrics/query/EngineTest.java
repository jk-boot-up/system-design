package com.jkbootup.metrics.query;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EngineTest {
    @TempDir
    Path dir;
    private TestStore s;

    @BeforeEach
    void open() throws IOException {
        s = new TestStore(dir);
    }

    @AfterEach
    void close() throws IOException {
        s.close();
    }

    @Test
    void theRateOfASteadyCounterIsItsSlope() throws IOException {
        s.load("c", "0 5 10 15 20 25 30");
        assertEquals("{} 0.5", s.at("rate(c[1m])", 60));
        assertEquals("{} 30", s.at("increase(c[1m])", 60));
    }

    @Test
    void aRestartOfTheProcessIsNotANegativeRate() throws IOException {
        s.load("c", "80 90 100 3 13 23 33");
        // Six samples in the window: 90 to 100, then 3 after the restart, then 30 more: 43 over 50 s, stretched to 60 s.
        assertEquals("{} 51.6", s.at("increase(c[1m])", 60));
    }

    @Test
    void aCounterIsNotStretchedBackBeyondZero() throws IOException {
        s.load("c", "_ _ _ 0 10 20 30");
        assertEquals("{} 30", s.at("increase(c[1m])", 60));
    }

    @Test
    void oneSampleIsNotEnoughForARate() throws IOException {
        s.load("c", "_ _ _ _ _ _ 5");
        assertEquals("", s.at("rate(c[1m])", 60));
    }

    @Test
    void aSelectorReturnsTheNewestSampleWithinFiveMinutes() throws IOException {
        s.load("g", "1 2 3");
        assertEquals("g{} 2", s.at("g", 19));
        assertEquals("g{} 3", s.at("g", 319));
        assertEquals("", s.at("g", 320));
        assertEquals("g{} 1", s.at("g offset 1m", 65));
    }

    @Test
    void aStaleMarkerEndsASeriesAtOnce() throws IOException {
        s.load("up", "1 1 stale");
        assertEquals("up{} 1", s.at("up", 19));
        assertEquals("", s.at("up", 20));
        assertEquals("{} 1", s.at("absent(up)", 20));
    }

    @Test
    void aggregationGroupsByLabels() throws IOException {
        s.load("m{job=\"a\",i=\"1\"}", "1").load("m{job=\"a\",i=\"2\"}", "3").load("m{job=\"b\",i=\"1\"}", "10");
        assertEquals("{job=\"a\"} 4; {job=\"b\"} 10", s.at("sum by (job) (m)", 0));
        assertEquals("{job=\"a\"} 2; {job=\"b\"} 10", s.at("avg(m) without (i)", 0));
        assertEquals("{} 14", s.at("sum(m)", 0));
        assertEquals("{} 3", s.at("count(m)", 0));
        assertEquals("{} 1", s.at("min(m)", 0));
        assertEquals("m{i=\"1\", job=\"b\"} 10; m{i=\"2\", job=\"a\"} 3", s.at("topk(2, m)", 0));
        assertEquals("m{i=\"1\", job=\"a\"} 1", s.at("bottomk(1, m)", 0));
        assertEquals("{} 3", s.at("quantile(0.5, m)", 0));
    }

    @Test
    void operatorsMatchSeriesByTheirLabels() throws IOException {
        s.load("errors{route=\"/a\"}", "2").load("errors{route=\"/b\"}", "0").load("total{route=\"/a\"}", "10").load("total{route=\"/b\"}", "5");
        assertEquals("{route=\"/a\"} 0.2; {route=\"/b\"} 0", s.at("errors / total", 0));
        assertEquals("errors{route=\"/a\"} 2", s.at("errors > 1", 0));
        assertEquals("{route=\"/a\"} 1; {route=\"/b\"} 0", s.at("errors > bool 1", 0));
        assertEquals("{route=\"/a\"} 0.2", s.at("errors / total > 0.1", 0));
        assertEquals("total{route=\"/a\"} 10", s.at("total and errors > 0", 0));
        assertEquals("total{route=\"/b\"} 5", s.at("total unless errors > 0", 0));
        assertEquals("errors{route=\"/b\"} 0; total{route=\"/a\"} 10", s.at("total > 7 or errors", 0));
    }

    @Test
    void ambiguousMatchesAreAnErrorNotAGuess() throws IOException {
        s.load("a{x=\"1\",y=\"1\"}", "1").load("a{x=\"1\",y=\"2\"}", "1").load("b{x=\"1\"}", "1");
        assertThrows(QueryException.class, () -> s.at("a / on(x) b", 0));
        assertEquals("{x=\"1\"} 2", s.at("sum by (x) (a) / on(x) b", 0));
        assertEquals("{x=\"1\"} 1", s.at("a{y=\"1\"} / ignoring(y) b", 0));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"1 + 2 * 3|7", "(1 + 2) * 3|9", "10 - 4 - 3|3", "-2 + 5|3", "7 % 4|3", "1 > bool 0|1", "2 * 3 == bool 6|1", "abs(-3)|3", "time()|30", "1e3|1000"})
    void numbers(String query, String expected) {
        assertEquals(expected, s.at(query, 30));
    }

    @Test
    void quantilesComeFromBuckets() throws IOException {
        s.load("d_bucket{le=\"0.1\"}", "0 50").load("d_bucket{le=\"0.5\"}", "0 90").load("d_bucket{le=\"1\"}", "0 100").load("d_bucket{le=\"+Inf\"}", "0 100");
        assertEquals("{} 0.1", s.at("histogram_quantile(0.5, increase(d_bucket[20s]))", 10));
        assertEquals("{} 0.4", s.at("histogram_quantile(0.8, d_bucket)", 10));           // 30 of the 40 in the bucket from 0.1 to 0.5
        assertEquals("{} 0.75", s.at("histogram_quantile(0.95, d_bucket)", 10));
    }

    @Test
    void beyondTheLastLimitTheLastLimitIsTheAnswer() throws IOException {
        s.load("d_bucket{le=\"1\"}", "10").load("d_bucket{le=\"+Inf\"}", "100");
        assertEquals("{} 1", s.at("histogram_quantile(0.99, d_bucket)", 0));
    }

    @Test
    void functionsOverTime() throws IOException {
        s.load("g", "4 8 6 2");
        assertEquals("{} 2", s.at("min_over_time(g[1m])", 30));
        assertEquals("{} 8", s.at("max_over_time(g[1m])", 30));
        assertEquals("{} 5", s.at("avg_over_time(g[1m])", 30));
        assertEquals("{} 20", s.at("sum_over_time(g[1m])", 30));
        assertEquals("{} 4", s.at("count_over_time(g[1m])", 30));
        assertEquals("g{} 2", s.at("last_over_time(g[1m])", 30));
        assertEquals("{} -0.4", s.at("irate(g[1m]) * 0 - 0.4", 30));
    }

    @Test
    void aGraphIsTheSameAsOneQueryPerStep() throws IOException {
        s.load("c{a=\"1\"}", "0 3 9 9 1 4 _ _ 20 25 30 31").load("c{a=\"2\"}", "5 5 5 6 7 8 9 stale _ _ 3 4");
        for (String q : new String[]{"rate(c[30s])", "c", "sum(c)", "max_over_time(c[40s]) - c", "c > 5", "topk(1, c)", "absent(c{a=\"2\"})"}) {
            Engine.Result graph = s.engine.range(q, 0, 150_000, 7_000);
            for (int i = 0; i < graph.times().length; i++) {
                int step = i;
                String fromGraph = ((Value.Vector) graph.value()).rows().stream().filter(r -> r.has().get(step)).map(r -> r.labels() + "=" + r.values()[step]).sorted().toList().toString();
                String single = ((Value.Vector) s.engine.instant(q, graph.times()[i]).value()).rows().stream().map(r -> r.labels() + "=" + r.values()[0]).sorted().toList().toString();
                assertEquals(single, fromGraph, q + " at " + graph.times()[i]);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "rate(c)", "c[5m]", "sum(", "c{a=}", "c{a=~\"(\"}", "{}", "{a=\"\"}", "1 > 2", "nonsense(c)", "c[0s]", "topk(c)", "1 +", "c c", "histogram_quantile(c, c)", "a and 1", "c{a~\"b\"}", "\u00e9"})
    void mistakesAreExplained(String query) {
        QueryException e = assertThrows(QueryException.class, () -> s.at(query, 0));
        assertTrue(e.getMessage().length() > 10, e.getMessage());
    }

    @Test
    void limitsHold() {
        assertThrows(QueryException.class, () -> s.engine.range("1", 0, 100_000_000, 1000));
        assertThrows(QueryException.class, () -> s.engine.range("1", 0, 10, 0));
        assertThrows(QueryException.class, () -> s.at("(".repeat(5000) + "1" + ")".repeat(5000), 0));
    }

    @Test
    void droppingTheNameMustNotMixTwoMetrics() throws IOException {
        s.load("a{x=\"1\"}", "0 1").load("b{x=\"1\"}", "0 2");
        assertThrows(QueryException.class, () -> s.at("rate({x=\"1\"}[1m])", 10));
    }
}
