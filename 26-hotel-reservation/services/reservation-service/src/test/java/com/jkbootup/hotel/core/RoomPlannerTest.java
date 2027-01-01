package com.jkbootup.hotel.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

class RoomPlannerTest {
    private static final LocalDate D = LocalDate.of(2027, 5, 3);

    private static Stay stay(int from, int to) { return new Stay(D.plusDays(from), D.plusDays(to)); }

    private static Map<Integer, Stay> random(Random r, int n) {
        Map<Integer, Stay> m = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) { int in = r.nextInt(20); m.put(i, stay(in, in + 1 + r.nextInt(6))); }
        return m;
    }

    /** The reason a counter per night is enough: checked against 3 000 random hotels. */
    @Test void everybody_gets_one_room_for_the_whole_stay_exactly_when_no_night_is_over_the_number_of_rooms() {
        Random r = new Random(31);
        int fits = 0;
        for (int i = 0; i < 3_000; i++) {
            Map<Integer, Stay> stays = random(r, 5 + r.nextInt(25));
            int rooms = 1 + r.nextInt(12);
            boolean enough = RoomPlanner.peak(stays.values()) <= rooms;
            assertThat(RoomPlanner.plan(stays, rooms).walked().isEmpty()).isEqualTo(enough);
            if (enough) fits++;
        }
        assertThat(fits).as("both cases must really occur").isBetween(300, 2_700);
    }

    @Test void nobody_ever_shares_a_room() {
        Random r = new Random(32);
        for (int i = 0; i < 500; i++) {
            Map<Integer, Stay> stays = random(r, 30);
            Map<Integer, Integer> given = RoomPlanner.plan(stays, 6).rooms();
            given.forEach((a, room) -> given.forEach((b, other) -> {
                if (a < b && room.equals(other)) assertThat(stays.get(a).overlaps(stays.get(b))).isFalse();
            }));
        }
    }

    @Test void promising_rooms_early_leaves_a_gap_that_counting_does_not_have() {
        // Two rooms. A stays night 0 and has room 1; B stays night 1 and was given room 2 in advance. C wants both nights.
        Stay a = stay(0, 1), b = stay(1, 2), c = stay(0, 2);
        assertThat(RoomPlanner.peak(java.util.List.of(a, b, c))).isEqualTo(2);
        boolean roomOneFree = !a.overlaps(c), roomTwoFree = !b.overlaps(c);
        assertThat(roomOneFree || roomTwoFree).as("with rooms promised, C is refused").isFalse();
        assertThat(RoomPlanner.plan(Map.of("a", a, "b", b, "c", c), 2).walked()).as("with rooms given at arrival, C fits").isEmpty();
    }

    @Test void a_room_is_used_again_on_the_day_it_is_left() {
        assertThat(RoomPlanner.plan(Map.of("a", stay(0, 2), "b", stay(2, 4)), 1).walked()).isEmpty();
    }
}
