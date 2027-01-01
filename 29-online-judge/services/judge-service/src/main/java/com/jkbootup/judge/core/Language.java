package com.jkbootup.judge.core;

/**
 * What a problem's limit means for each language. The limit is written for a fast compiled program; a slower language gets a factor, and a language
 * with a slow start gets that start for free, because it says nothing about the solution.
 */
public enum Language {
    JAVA(2, 500), PYTHON(4, 100);

    private final int factor, startMillis;

    Language(int factor, int startMillis) {
        this.factor = factor;
        this.startMillis = startMillis;
    }

    public Limits limits(int problemCpuMillis, int memoryMb) {
        long cpu = (long) problemCpuMillis * factor + startMillis;
        // The clock is only there to stop programs that wait. It is generous, so that a busy machine does not turn into a verdict.
        return new Limits(cpu, 3 * cpu + 2000, memoryMb, 1_000_000, 64);
    }

    public record Limits(long cpuMillis, long wallMillis, int memoryMb, int outputBytes, int processes) { }
}
