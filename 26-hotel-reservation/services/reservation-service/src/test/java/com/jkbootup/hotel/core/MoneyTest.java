package com.jkbootup.hotel.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.jkbootup.hotel.core.Pricing.Quote;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class MoneyTest {
    @Test void a_flexible_stay_costs_the_sum_of_its_nights() {
        assertThat(Pricing.quote(List.of(11_000L, 13_200L, 13_200L), RatePlan.FLEX, 1)).isEqualTo(new Quote(37_400, 11_000));
        assertThat(Pricing.quote(List.of(11_000L, 13_200L, 13_200L), RatePlan.FLEX, 2)).isEqualTo(new Quote(74_800, 22_000));
    }

    @Test void the_saver_plan_is_twelve_percent_cheaper_and_rounds_each_night() {
        // 88 % of 10 101 is 8 888.88, so every night is 8 889 and three nights are 26 667, not round(26 666.64)
        assertThat(Pricing.quote(Collections.nCopies(3, 10_101L), RatePlan.SAVER, 1).totalCents()).isEqualTo(3 * 8_889);
    }

    @Test void a_week_is_cheaper_per_night_than_six_nights() {
        assertThat(Pricing.quote(Collections.nCopies(6, 10_000L), RatePlan.FLEX, 1).totalCents()).isEqualTo(60_000);
        assertThat(Pricing.quote(Collections.nCopies(7, 10_000L), RatePlan.FLEX, 1).totalCents()).isEqualTo(63_000);
    }

    @Test void refunds_follow_the_plan() {
        assertThat(RatePlan.FLEX.refund(37_400, 11_000, true)).isEqualTo(37_400);
        assertThat(RatePlan.FLEX.refund(37_400, 11_000, false)).isEqualTo(26_400);
        assertThat(RatePlan.SAVER.refund(37_400, 11_000, true)).isZero();
    }

    @Test void a_refund_is_never_negative_and_never_more_than_was_paid() {
        Random r = new Random(7);
        for (int i = 0; i < 2_000; i++) {
            List<Long> nights = r.longs(1 + r.nextInt(12), 1, 90_000).boxed().toList();
            for (RatePlan p : RatePlan.values()) {
                Quote q = Pricing.quote(nights, p, 1 + r.nextInt(5));
                for (boolean inTime : new boolean[] {true, false}) assertThat(p.refund(q.totalCents(), q.firstNightCents(), inTime)).isBetween(0L, q.totalCents());
            }
        }
    }

    @Test void the_sell_limit_rounds_down() {
        assertThat(Overbooking.sellLimit(40, 5)).isEqualTo(42);
        assertThat(Overbooking.sellLimit(9, 5)).isEqualTo(9);
        assertThat(Overbooking.sellLimit(40, 0)).isEqualTo(40);
    }

    @Test void arrivals_are_a_probability_distribution_with_the_right_mean() {
        double[] p = Overbooking.arrivals(42, 0.93);
        double sum = 0, mean = 0;
        for (int k = 0; k < p.length; k++) { sum += p[k]; mean += k * p[k]; }
        assertThat(sum).isCloseTo(1, within(1e-12));
        assertThat(mean).isCloseTo(42 * 0.93, within(1e-9));
    }

    @Test void the_advice_is_the_cheapest_of_all_limits() {
        Overbooking.Outcome best = Overbooking.advise(40, 0.93, 110, 300);
        for (int limit = 40; limit <= 52; limit++) assertThat(best.cost(110, 300)).isLessThanOrEqualTo(Overbooking.outcome(40, limit, 0.93).cost(110, 300) + 1e-9);
        assertThat(best.limit()).isGreaterThan(40);
    }

    @Test void expensive_walks_or_loyal_guests_mean_no_overbooking() {
        assertThat(Overbooking.advise(40, 1.0, 110, 300).limit()).isEqualTo(40);
        assertThat(Overbooking.advise(3, 0.95, 110, 5_000).limit()).isEqualTo(3);
    }

    @Test void a_simulation_of_many_evenings_agrees_with_the_formula() {
        Random r = new Random(2026);
        int evenings = 100_000, withWalk = 0;
        for (int e = 0; e < evenings; e++) {
            int came = 0;
            for (int g = 0; g < 42; g++) if (r.nextDouble() < 0.93) came++;
            if (came > 40) withWalk++;
        }
        assertThat(withWalk / (double) evenings).isCloseTo(Overbooking.outcome(40, 42, 0.93).walkProbability(), within(0.005));
    }
}
