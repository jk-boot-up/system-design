package com.jkbootup.judge.runner.core;

/**
 * What one run may use. The verdict is about {@code cpuMillis}; the program is only stopped at {@link #killCpuMillis()}, a quarter later, so that
 * a run which ends just over the limit gives a real measurement that can be repeated instead of "killed, unknown".
 */
public record Limits(long cpuMillis, long wallMillis, int memoryMb, int outputBytes, int processes) {
    public Limits {
        if (cpuMillis < 1 || wallMillis < cpuMillis || memoryMb < 1 || outputBytes < 1 || processes < 1) {
            throw new IllegalArgumentException("limits must be positive, and wall time at least the processor time");
        }
    }

    public long killCpuMillis() { return cpuMillis + cpuMillis / 4; }

    /** The kernel's own limit counts whole seconds; it is the net under the supervisor's finer check, so it is rounded up. */
    public long cpuSecondsCeiling() { return (killCpuMillis() + 999) / 1000 + 1; }
}
