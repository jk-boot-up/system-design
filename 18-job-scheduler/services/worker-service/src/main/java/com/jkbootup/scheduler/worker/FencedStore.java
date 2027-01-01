package com.jkbootup.scheduler.worker;

import java.util.HashMap;
import java.util.Map;

/**
 * The rule a target must follow so that running a task twice does no harm. Two checks, for two different problems:
 * <ul>
 *   <li>the effect key stops the <em>same</em> work from counting twice: the answer got lost and the task ran again;</li>
 *   <li>the fencing token stops an <em>older</em> attempt from writing after a newer one: a frozen worker woke up.</li>
 * </ul>
 */
public final class FencedStore {
    public enum Answer { WRITTEN, ALREADY_DONE, STALE_TOKEN }
    public record Entry(String value, long highestToken, int writes, int duplicates, int stale) {}

    private static final class Cell {
        String value, lastEffect;
        long highestToken;
        int writes, duplicates, stale;
    }

    private final Map<String, Cell> cells = new HashMap<>();

    /** @param token null means the caller sends no token, as a careless client would: then nothing protects the value */
    public synchronized Answer put(String resource, String value, String effectKey, Long token) {
        Cell c = cells.computeIfAbsent(resource, k -> new Cell());
        if (token != null) {
            if (token < c.highestToken) { c.stale++; return Answer.STALE_TOKEN; }
            c.highestToken = token;                                  // remembered even when the effect is a repeat: the older attempt must lose from now on
            if (effectKey.equals(c.lastEffect)) { c.duplicates++; return Answer.ALREADY_DONE; }
        }
        c.value = value;
        c.lastEffect = effectKey;
        c.writes++;
        return Answer.WRITTEN;
    }

    public synchronized Entry get(String resource) {
        Cell c = cells.get(resource);
        return c == null ? new Entry(null, 0, 0, 0, 0) : new Entry(c.value, c.highestToken, c.writes, c.duplicates, c.stale);
    }
}
