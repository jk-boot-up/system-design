package com.jkbootup.judge.runner.core;

/**
 * What the supervisor saw of one run. It holds facts, not a verdict: the supervisor never knows the expected answer, so a program that broke
 * out of its cage would still find no answers to steal.
 */
public record Outcome(Stop stop, int exitCode, long cpuMillis, long wallMillis, long memoryKb, int peakProcesses, byte[] output, String stderr) {
    public boolean diedFromSignal() { return exitCode > 128; }
    public int signal() { return diedFromSignal() ? exitCode - 128 : 0; }
}
