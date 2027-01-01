package com.jkbootup.leaderboard.core;

import java.time.Instant;

/** A board with a beginning and an end. The id is a pure function of the time, so every node names it the same without asking anyone. */
public record BoardWindow(Kind kind, String id, Instant start, Instant end) {
    public enum Kind { DAILY, WEEKLY, SEASON }

    public boolean contains(Instant t) { return !t.isBefore(start) && t.isBefore(end); }

    public long keyFor(long score, Instant at) {
        if (!contains(at)) throw new IllegalArgumentException(at + " is outside " + id);
        return RankKey.encode(score, at.getEpochSecond() - start.getEpochSecond());
    }

    public Instant reachedAt(long key) { return start.plusSeconds(RankKey.secondsIntoBoard(key)); }
}
