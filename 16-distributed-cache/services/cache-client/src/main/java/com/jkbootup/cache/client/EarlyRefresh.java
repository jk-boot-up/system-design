package com.jkbootup.cache.client;

/**
 * Decides whether a caller should reload a value that has not expired yet.
 *
 * <p>Each caller throws a die. The closer the end of the life, and the longer a load takes, the more likely the answer is yes, so with
 * many callers one of them reloads shortly before the end and nobody ever finds the key missing. The negative logarithm of a uniform
 * number is what makes it work without coordination: large values are rare, so rarely asked keys are almost never reloaded early,
 * while a key that is asked a thousand times per second is reloaded a few load times before its end.
 */
public final class EarlyRefresh {
    private EarlyRefresh() {
    }

    /**
     * @param uniform a random number in (0, 1]
     * @param beta    1 is the usual choice; more means earlier
     */
    public static boolean shouldRefresh(long remainingMillis, double loadMillis, double beta, double uniform) {
        return remainingMillis >= 0 && -Math.log(uniform) * loadMillis * beta >= remainingMillis;
    }
}
