package com.jkbootup.objects.core;

/**
 * How likely is it to lose a stripe? A birth-and-death chain: the state is the number of lost shards; losses push it up, repairs push it down, and
 * one loss more than the parity count ends it. The mean time until that end has a closed form with positive terms only, so nothing cancels out in
 * floating point even for results like 10^-12.
 *
 * <p>The model assumes that disks fail independently. They do not: a rack loses power, a release has a bug, a person deletes a bucket. Read the result as
 * "disks will not be the reason", not as a promise.
 */
public final class DurabilityModel {
    private DurabilityModel() {}

    /** Mean time to data loss of one stripe, in years. */
    public static double meanYearsToLoss(int k, int m, double annualFailureRate, double repairHours) {
        int n = k + m;
        double repairsPerYear = 8766 / repairHours, total = 0;
        for (int j = 0; j <= m; j++) {
            double term = 1 / ((n - j) * annualFailureRate);
            total += term;
            for (int i = j; i >= 1; i--) {                  // ways that fell back from j to i - 1 before they went on
                term *= i * repairsPerYear / ((n - i + 1) * annualFailureRate);
                total += term;
            }
        }
        return total;
    }

    public static double annualLossProbability(int k, int m, double annualFailureRate, double repairHours) {
        return -Math.expm1(-1 / meanYearsToLoss(k, m, annualFailureRate, repairHours));
    }

    public static double nines(double lossProbability) { return -Math.log10(lossProbability); }

    public static double overhead(int k, int m) { return (double) (k + m) / k; }
}
