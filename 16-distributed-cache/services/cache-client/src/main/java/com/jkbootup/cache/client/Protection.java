package com.jkbootup.cache.client;

/** Which defences against stampedes and hot keys are on. Everything is on in production; the others exist to show what each one does. */
public record Protection(boolean singleFlight, boolean lease, boolean earlyRefresh, boolean nearCache) {
    public static final Protection NONE = new Protection(false, false, false, false);
    /** One load per process. */
    public static final Protection LOCAL = new Protection(true, false, false, false);
    /** One load in the whole fleet. */
    public static final Protection LEASED = new Protection(true, true, false, false);
    public static final Protection FULL = new Protection(true, true, true, true);

    public static Protection named(String name) {
        return switch (name) {
            case "none" -> NONE;
            case "local" -> LOCAL;
            case "leased" -> LEASED;
            case "full" -> FULL;
            default -> throw new IllegalArgumentException("protection is one of none, local, leased, full");
        };
    }
}
