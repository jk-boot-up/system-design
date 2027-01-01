package com.jkbootup.judge.runner.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.Set;
import java.util.StringJoiner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CoreTest {
    static final Limits LIMITS = new Limits(1000, 5000, 128, 1000, 32);

    static Outcome run(Stop stop, int exit, long cpu, String output) { return new Outcome(stop, exit, cpu, cpu + 20, 9000, 1, bytes(output), ""); }
    static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    @ParameterizedTest
    @CsvSource({
            "NONE,   0,  400, 42,  ACCEPTED",
            "NONE,   0,  400, 41,  WRONG_ANSWER",
            "NONE,   1,  400, 42,  RUNTIME_ERROR",
            "NONE, 139,  400, 42,  RUNTIME_ERROR",
            "NONE,   0, 1001, 42,  TIME_LIMIT",
            "NONE,   0, 1000, 42,  ACCEPTED",
            "CPU,  137, 1250, '',  TIME_LIMIT",
            "WALL, 137,   10, '',  TIME_LIMIT",
            "MEMORY, 137, 900, '', MEMORY_LIMIT",
            "OUTPUT, 137, 900, '', OUTPUT_LIMIT"})
    void theCauseDecidesTheVerdict(Stop stop, int exit, long cpu, String output, Verdict expected) {
        assertThat(Classifier.classify(run(stop, exit, cpu, output), LIMITS, o -> new String(o).equals("42"))).isEqualTo(expected);
    }

    @Test void aFullJavaHeapIsAMemoryVerdictButAnOrdinaryExitCodeThreeIsNot() {
        Outcome heap = new Outcome(Stop.NONE, 3, 100, 100, 0, 1, new byte[0], "Terminating due to java.lang.OutOfMemoryError: Java heap space");
        assertThat(Classifier.classify(heap, LIMITS, o -> true)).isEqualTo(Verdict.MEMORY_LIMIT);
        assertThat(Classifier.classify(run(Stop.NONE, 3, 100, ""), LIMITS, o -> true)).isEqualTo(Verdict.RUNTIME_ERROR);
    }

    @Test void anUnfinishedRunNeverReachesTheChecker() {
        for (Stop s : Stop.values()) {
            if (s != Stop.NONE) Classifier.classify(run(s, 137, 10, ""), LIMITS, o -> { throw new AssertionError("checked a stopped run"); });
        }
    }

    @Test void onlyARunJustOverTheLimitIsRepeatedAndAtMostTwice() {
        Outcome near = run(Stop.NONE, 0, 1100, "42");
        assertThat(RerunPolicy.again(near, LIMITS, 1)).isTrue();
        assertThat(RerunPolicy.again(near, LIMITS, 2)).isTrue();
        assertThat(RerunPolicy.again(near, LIMITS, 3)).isFalse();
        assertThat(RerunPolicy.again(run(Stop.NONE, 0, 900, "42"), LIMITS, 1)).isFalse();
        assertThat(RerunPolicy.again(run(Stop.CPU, 137, 1250, ""), LIMITS, 1)).isFalse();
    }

    @Test void aRunThatOnlyWaitedIsTriedOnceMore() {
        Outcome waited = run(Stop.WALL, 137, 15, "");
        assertThat(RerunPolicy.again(waited, LIMITS, 1)).isTrue();
        assertThat(RerunPolicy.again(waited, LIMITS, 2)).isFalse();
    }

    @Test void theBestRunCountsAndAFinishedOneBeatsAStoppedOne() {
        Outcome slow = run(Stop.NONE, 0, 1100, "42"), fast = run(Stop.NONE, 0, 980, "42"), stopped = run(Stop.WALL, 137, 10, "");
        assertThat(RerunPolicy.better(slow, fast)).isSameAs(fast);
        assertThat(RerunPolicy.better(fast, slow)).isSameAs(fast);
        assertThat(RerunPolicy.better(stopped, slow)).isSameAs(slow);
        assertThat(RerunPolicy.better(null, slow)).isSameAs(slow);
    }

    @Test void theKernelLimitLiesAboveTheKillLineWhichLiesAboveTheVerdictLine() {
        Random random = new Random(29);
        for (int i = 0; i < 1000; i++) {
            Limits l = new Limits(1 + random.nextInt(20_000), 60_000, 64, 10, 1);
            assertThat(l.killCpuMillis()).isGreaterThanOrEqualTo(l.cpuMillis());
            assertThat(l.cpuSecondsCeiling() * 1000).isGreaterThan(l.killCpuMillis());
        }
        assertThatThrownBy(() -> new Limits(1000, 500, 64, 10, 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({"'1 2 3', '1 2 3', true", "'1 2 3', '1\n2\r\n3\n', true", "'1 2 3', '1 2', false", "'1 2', '1 2 3', false", "'12', '1 2', false",
            "'', '   \n', true", "'', 'x', false", "'é', 'é', true", "'Yes', 'YES', false"})
    void tokensIgnoreWhiteSpaceOnly(String expected, String actual, boolean same) {
        assertThat(new Checker.Tokens().matches(bytes(expected), bytes(actual))).isEqualTo(same);
    }

    @ParameterizedTest
    @CsvSource({"0.5, 0.5000004, true", "0.5, 0.50001, false", "1000000, 1000000.9, true", "0.5, nan, false", "0.5, NaN, false", "0.5, Infinity, false",
            "impossible, impossible, true", "impossible, 0, false", "0, -0.0000001, true"})
    void numbersMayDifferALittle(String expected, String actual, boolean same) {
        assertThat(new Checker.Numbers(1e-6).matches(bytes(expected), bytes(actual))).isEqualTo(same);
    }

    @Test void tokensAgreeWithAPlainSplitOnRandomText() {
        Random random = new Random(2929);
        String alphabet = "ab \n\t";
        for (int i = 0; i < 5000; i++) {
            String x = text(random, alphabet), y = random.nextInt(3) == 0 ? x.replace(" ", " \n") : text(random, alphabet);
            boolean plain = java.util.List.of(x.strip().split("\\s+")).equals(java.util.List.of(y.strip().split("\\s+")));
            assertThat(new Checker.Tokens().matches(bytes(x), bytes(y))).as("<%s> <%s>", x, y).isEqualTo(plain);
        }
    }

    private static String text(Random r, String alphabet) {
        StringBuilder s = new StringBuilder();
        for (int n = r.nextInt(8); n > 0; n--) s.append(alphabet.charAt(r.nextInt(alphabet.length())));
        return s.toString();
    }

    static Preflight.Facts closed() { return new Preflight.Facts(true, 2, 0xC0, true, Set.of("lo", "tunl0"), "469762048", "128", false); }

    @Test void aClosedCageStarts() { assertThat(Preflight.openWalls(closed(), Set.of())).isEmpty(); }

    @Test void everyOpenWallIsNamed() {
        var open = Preflight.openWalls(new Preflight.Facts(false, 0, 0xA80425FBL, false, Set.of("lo", "eth0"), "max", "max", true), Set.of());
        StringJoiner names = new StringJoiner(",");
        open.forEach(o -> names.add(o.substring(0, o.indexOf(':'))));
        assertThat(names.toString()).isEqualTo("privileges,seccomp,capabilities,readonly,network,memory,pids,shm");
    }

    @Test void aWaiverOpensExactlyOneWall() {
        var facts = new Preflight.Facts(true, 0, 0xC0, true, Set.of("lo", "eth0"), "1", "1", false);
        assertThat(Preflight.openWalls(facts, Set.of("network"))).singleElement().asString().startsWith("seccomp");
    }
}
