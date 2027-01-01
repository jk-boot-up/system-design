package com.jkbootup.judge.runner.core;

/**
 * A neighbour on the same machine can make a correct program a little slower, never faster. So a run that is only just too slow is repeated, and
 * the best time counts. A run that is far too slow is not repeated: that would cost three times the machine for the most expensive programs.
 */
public final class RerunPolicy {
    public static final int MAX_RUNS = 3;

    private RerunPolicy() { }

    public static boolean again(Outcome run, Limits limits, int runsSoFar) {
        if (runsSoFar >= MAX_RUNS) return false;
        return switch (run.stop()) {
            // Finished by itself between the limit and the kill line.
            case NONE -> run.cpuMillis() > limits.cpuMillis();
            // The clock ran out while the program had barely used the processor: it slept, or the machine starved it. One more try tells which.
            case WALL -> runsSoFar == 1 && run.cpuMillis() < limits.cpuMillis();
            case CPU, MEMORY, OUTPUT -> false;
        };
    }

    public static Outcome better(Outcome a, Outcome b) {
        if (a == null) return b;
        if ((a.stop() == Stop.NONE) != (b.stop() == Stop.NONE)) return a.stop() == Stop.NONE ? a : b;
        return b.cpuMillis() < a.cpuMillis() ? b : a;
    }
}
