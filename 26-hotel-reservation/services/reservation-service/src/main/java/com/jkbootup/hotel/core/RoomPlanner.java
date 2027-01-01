package com.jkbootup.hotel.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeMap;

/**
 * Gives rooms to stays, and shows why the system may sell counts instead of rooms.
 *
 * <p>Taken in order of arrival, stays fit into R rooms exactly when no night has more than R of them: a new arrival can only fail to find a
 * room when R other guests are in the house that same night. So a counter per night is a complete check. This holds only while nobody has a
 * room number yet. Once rooms are promised in advance, a hotel with a free room every night can still have none that is free for the whole stay.
 */
public final class RoomPlanner {
    private RoomPlanner() {}

    /** @param rooms room index (from 0) per stay that got one; @param walked the stays that did not */
    public record Plan<K>(Map<K, Integer> rooms, List<K> walked) {}

    public static <K> Plan<K> plan(Map<K, Stay> stays, int rooms) {
        PriorityQueue<Integer> free = new PriorityQueue<>();
        for (int i = 0; i < rooms; i++) free.add(i);
        record Leaving(Stay stay, int room) {}
        PriorityQueue<Leaving> house = new PriorityQueue<>(Comparator.comparing((Leaving l) -> l.stay.checkOut()));
        Map<K, Integer> given = new LinkedHashMap<>();
        List<K> walked = new ArrayList<>();
        stays.entrySet().stream().sorted(Comparator.comparing(e -> e.getValue().checkIn())).forEach(e -> {
            while (!house.isEmpty() && !house.peek().stay.checkOut().isAfter(e.getValue().checkIn())) free.add(house.poll().room);
            Integer room = free.poll();
            if (room == null) { walked.add(e.getKey()); return; }
            given.put(e.getKey(), room);
            house.add(new Leaving(e.getValue(), room));
        });
        return new Plan<>(given, walked);
    }

    /** The largest number of stays on one night. */
    public static int peak(Iterable<Stay> stays) {
        TreeMap<java.time.LocalDate, Integer> change = new TreeMap<>();
        for (Stay s : stays) {
            change.merge(s.checkIn(), 1, Integer::sum);
            change.merge(s.checkOut(), -1, Integer::sum);
        }
        int now = 0, peak = 0;
        for (int c : change.values()) peak = Math.max(peak, now += c);
        return peak;
    }
}
