package com.jkbootup.maps.core.traffic;

/**
 * Everything known about the present speed of one region's roads. It is always the whole state of the region, never a change: a reader that missed
 * ten of them needs only the newest.
 *
 * @param edges    road ids, rising
 * @param kmh      measured speed
 * @param vehicles how many different vehicles measured it, at most 127
 */
public record RegionSpeeds(int region, String edition, long atMillis, int[] edges, byte[] kmh, byte[] vehicles) {
    public static RegionSpeeds empty(int region, String edition) { return new RegionSpeeds(region, edition, 0, new int[0], new byte[0], new byte[0]); }
}
