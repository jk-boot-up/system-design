package com.jkbootup.judge.runner.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ProcessesTest {
    @Test void aProgramCannotFoolTheClockWithItsName() {
        String honest = "42 (python3) S 1 42 42 0 -1 4194304 1 2 3 4 150 25 10 5 20 0 1 0 100 0 0";
        String liar = "42 (x) S 1 1 1 1 1 1 1 1 1 1 0 0 0 0) S 1 42 42 0 -1 4194304 1 2 3 4 150 25 10 5 20 0 1 0 100 0 0";
        assertThat(Processes.ticks(honest)).isEqualTo(190);
        assertThat(Processes.ticks(liar)).isEqualTo(190);
    }

    @Test void theStatusOfAProcess() {
        var s = Processes.Status.parse("Name:\tjava\nState:\tS (sleeping)\nUid:\t20101\t20101\t20101\t20101\nVmRSS:\t   51234 kB\nThreads:\t12\n");
        assertThat(s).isEqualTo(new Processes.Status(20101, false, 12, 51234));
        assertThat(Processes.Status.parse("State:\tZ (zombie)\nUid:\t20101\t1\t1\t1\n").zombie()).isTrue();
    }

    @Test void theReportOfTheLauncher() {
        assertThat(Cage.Report.parse("exit 0\nwall 480\n0m0.001s 0m0.002s\n0m0.120s 0m0.031s\n")).isEqualTo(new Cage.Report(151, 480, 0, true));
        assertThat(Cage.Report.parse("exit 137\nwall 61100\n0m0.000s 0m0.000s\n1m1.000s 0m0.001s\n")).isEqualTo(new Cage.Report(61_001, 61_100, 137, true));
    }

    /** Regression: the launcher once wrote no times at all, and every wall time was 0 without anybody noticing. A missing measurement must be seen. */
    @Test void aReportWithoutTimesIsNotComplete() {
        assertThat(Cage.Report.parse("exit 0\n").complete()).isFalse();
        assertThat(Cage.Report.parse("").complete()).isFalse();
        assertThat(Cage.Report.parse("").exitCode()).isEqualTo(137);
    }

    @Test void sharedPagesCountOnceButNeverLessThanTheLargestProcess() {
        var fourteen = new Processes.Usage(14, 0, 95_000, 9_000);
        assertThat(Processes.memoryKb(fourteen, 40_000, 55_000)).isEqualTo(15_000);
        assertThat(Processes.memoryKb(fourteen, 40_000, 39_000)).isEqualTo(9_000);
        assertThat(Processes.memoryKb(fourteen, 40_000, 400_000)).isEqualTo(95_000);
        assertThat(Processes.memoryKb(fourteen, -1, 55_000)).as("unknown is never an excuse").isEqualTo(95_000);
    }
}
