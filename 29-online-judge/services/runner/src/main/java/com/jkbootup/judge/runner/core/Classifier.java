package com.jkbootup.judge.runner.core;

/**
 * Turns the facts of a run into a verdict. The order matters: a program that is stopped for memory also has a bad exit code and unfinished
 * output, and the reader wants the cause, not the last symptom.
 */
public final class Classifier {
    private static final String JAVA_OUT_OF_MEMORY = "java.lang.OutOfMemoryError";
    private static final int JAVA_EXIT_ON_OUT_OF_MEMORY = 3;

    private Classifier() { }

    /** @param answerMatches asked only when the run ended well */
    public static Verdict classify(Outcome run, Limits limits, java.util.function.Predicate<byte[]> answerMatches) {
        if (run.stop() == Stop.OUTPUT) return Verdict.OUTPUT_LIMIT;
        if (run.stop() == Stop.MEMORY || outOfJavaHeap(run)) return Verdict.MEMORY_LIMIT;
        if (run.stop() == Stop.CPU || run.stop() == Stop.WALL || run.cpuMillis() > limits.cpuMillis()) return Verdict.TIME_LIMIT;
        if (run.exitCode() != 0) return Verdict.RUNTIME_ERROR;
        return answerMatches.test(run.output()) ? Verdict.ACCEPTED : Verdict.WRONG_ANSWER;
    }

    /** The Java heap is full long before the process reaches its limit, and the virtual machine is told to exit at once when that happens. */
    private static boolean outOfJavaHeap(Outcome run) {
        return run.exitCode() == JAVA_EXIT_ON_OUT_OF_MEMORY && run.stderr().contains(JAVA_OUT_OF_MEMORY);
    }
}
