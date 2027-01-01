package com.jkbootup.maps.core.traffic;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/** The usual speed of every road in each hour of the week: one byte per road and hour, 168 rows. The city keeps UTC. */
public final class SpeedProfile {
    public static final int SLOTS = 168;
    private final byte[][] kmh;

    public SpeedProfile(byte[][] kmh) {
        if (kmh.length != SLOTS) throw new IllegalArgumentException("168 hours expected, got " + kmh.length);
        this.kmh = kmh;
    }

    /** Hour of the week, Monday 00:00 is 0. */
    public static int slot(long epochMillis) {
        ZonedDateTime t = Instant.ofEpochMilli(epochMillis).atZone(ZoneOffset.UTC);
        return (t.getDayOfWeek().getValue() - 1) * 24 + t.getHour();
    }

    public int kmh(int edge, int slot) { return kmh[slot][edge]; }

    /** Between the middles of two hours the speed changes evenly, so an arrival time does not jump when the clock strikes. */
    public double kmhAt(int edge, long epochMillis) {
        double hours = Math.floorMod(epochMillis - 1_800_000, 3_600_000L) / 3_600_000.0;
        int a = slot(epochMillis - 1_800_000), b = (a + 1) % SLOTS;
        return kmh[a][edge] * (1 - hours) + kmh[b][edge] * hours;
    }

    public byte[] row(int slot) { return kmh[slot]; }
}
