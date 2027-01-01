package com.jkbootup.judge.core;

/**
 * How many runners are needed. Processor load would be the wrong signal: a runner is busy or idle, and at full load it says "100 %" for a queue of one and for a
 * queue of ten thousand. The plan asks how long the waiting work would take and how long people may wait.
 */
public record RunnerPlan(int min, int max, double targetSeconds) {
    public RunnerPlan {
        if (min < 1 || max < min || !(targetSeconds > 0)) throw new IllegalArgumentException("need 1 <= min <= max and a target above zero");
    }

    public int desired(long queued, long running, double secondsPerTask, int current) {
        // Everybody who is busy stays, plus enough hands to empty the queue within the target.
        long wanted = running + (long) Math.ceil(queued * secondsPerTask / targetSeconds);
        // Up at once, down by a quarter at a time: a contest comes back in waves, and a new machine takes a minute to arrive.
        int floor = current - Math.max(1, current / 4);
        return (int) Math.clamp(Math.max(wanted, floor), min, max);
    }
}
