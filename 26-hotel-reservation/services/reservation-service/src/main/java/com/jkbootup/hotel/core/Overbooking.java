package com.jkbootup.hotel.core;

/**
 * How many reservations to accept for a number of rooms, when some guests never arrive.
 *
 * <p>Guests are treated as independent, each arriving with the same probability, so arrivals follow a binomial distribution. A group that
 * cancels together breaks that assumption, which is why the result is advice to a person and the percentage is capped.
 */
public final class Overbooking {
    private Overbooking() {}

    /** Rounded down: 40 rooms with 5 % sell 42, and 9 rooms with 5 % sell 9. */
    public static int sellLimit(int rooms, int percent) { return rooms + rooms * percent / 100; }

    /**
     * @param walkProbability  chance that at least one guest finds no room
     * @param expectedWalks    guests without a room, on average
     * @param expectedEmpty    rooms that stay empty, on average
     */
    public record Outcome(int limit, double walkProbability, double expectedWalks, double expectedEmpty) {
        double cost(double emptyCost, double walkCost) { return expectedEmpty * emptyCost + expectedWalks * walkCost; }
    }

    public static Outcome outcome(int rooms, int limit, double showRate) {
        double[] p = arrivals(limit, showRate);
        double walk = 0, walks = 0, empty = 0;
        for (int k = 0; k <= limit; k++) {
            if (k > rooms) { walk += p[k]; walks += p[k] * (k - rooms); } else empty += p[k] * (rooms - k);
        }
        return new Outcome(limit, walk, walks, empty);
    }

    /** The limit with the lowest expected cost. The cost has one minimum, so the search ends when it rises again. */
    public static Outcome advise(int rooms, double showRate, double emptyCost, double walkCost) {
        if (rooms < 1 || showRate <= 0 || showRate > 1 || emptyCost < 0 || walkCost <= 0) throw new IllegalArgumentException("rooms, show rate and costs must be positive, and the show rate at most 1");
        Outcome best = outcome(rooms, rooms, showRate);
        for (int limit = rooms + 1; limit <= rooms * 13 / 10; limit++) {
            Outcome next = outcome(rooms, limit, showRate);
            if (next.cost(emptyCost, walkCost) >= best.cost(emptyCost, walkCost)) break;
            best = next;
        }
        return best;
    }

    /** Probability of k arrivals out of n, adding one guest at a time: no factorials, so nothing overflows. */
    static double[] arrivals(int n, double showRate) {
        double[] p = new double[n + 1];
        p[0] = 1;
        for (int i = 1; i <= n; i++) {
            for (int k = i; k > 0; k--) p[k] = p[k] * (1 - showRate) + p[k - 1] * showRate;
            p[0] *= 1 - showRate;
        }
        return p;
    }
}
