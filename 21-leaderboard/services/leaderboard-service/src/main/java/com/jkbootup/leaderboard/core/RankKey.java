package com.jkbootup.leaderboard.core;

/**
 * Packs a score and the time it was reached into one number, so that "higher score first, then earlier" becomes "larger number first".
 *
 * <pre>
 *   bit 52 ............ 22 | 21 ............ 0
 *        score (31 bits)   |  seconds LEFT until 2^22 seconds have passed since the board opened
 * </pre>
 *
 * <p>Why 53 bits and not 64: a Redis sorted set stores its scores as IEEE 754 doubles, and those hold every whole number only up to 2^53. One bit
 * more, and two different keys could silently become the same.
 *
 * <p>Why the packing matters beyond ties: the best result of a player is now simply the <em>maximum</em> of their keys. A maximum does not care about
 * order or repetition, so a score may be applied twice, late, or by two processes at once and the board still ends up the same.
 */
public final class RankKey {
    public static final int TIME_BITS = 22;
    public static final long MAX_SCORE = (1L << 31) - 1;
    /** 4,194,303 seconds, 48.5 days: the longest a board may stay open. */
    public static final long MAX_SECONDS = (1L << TIME_BITS) - 1;

    private RankKey() {}

    public static long encode(long score, long secondsIntoBoard) {
        if (score < 0 || score > MAX_SCORE) throw new IllegalArgumentException("score out of range: " + score);
        if (secondsIntoBoard < 0 || secondsIntoBoard > MAX_SECONDS) throw new IllegalArgumentException("time outside the board: " + secondsIntoBoard);
        return (score << TIME_BITS) | (MAX_SECONDS - secondsIntoBoard);
    }

    public static long score(long key) { return key >>> TIME_BITS; }

    public static long secondsIntoBoard(long key) { return MAX_SECONDS - (key & MAX_SECONDS); }
}
