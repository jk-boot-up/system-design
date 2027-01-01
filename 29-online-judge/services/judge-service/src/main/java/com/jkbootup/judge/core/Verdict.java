package com.jkbootup.judge.core;

public enum Verdict {
    ACCEPTED, WRONG_ANSWER, TIME_LIMIT, MEMORY_LIMIT, OUTPUT_LIMIT, RUNTIME_ERROR, COMPILE_ERROR,
    /** The judge failed, not the program. It never costs a contestant anything. */
    INTERNAL_ERROR;

    public boolean costsPenalty() { return this != ACCEPTED && this != COMPILE_ERROR && this != INTERNAL_ERROR; }
}
