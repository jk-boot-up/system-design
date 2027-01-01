package com.jkbootup.maps.app.shared;

import com.jkbootup.maps.core.match.HmmMatcher;
import com.jkbootup.maps.core.match.Observation;
import com.jkbootup.maps.core.traffic.RegionSpeeds;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The messages on the log, as bytes. Each begins with a version. Positions are written a million times a second in a real city, so a position takes
 * 16 bytes here instead of about 60 as JSON.
 */
public final class Wire {
    public static final String POSITIONS = "gps-positions", OBSERVATIONS = "road-observations", SPEEDS = "region-speeds";
    public static final int PARTITIONS = 4;
    private static final byte VERSION = 1;

    private Wire() {}

    public record Positions(long vehicle, List<HmmMatcher.Point> points) {}

    /** The observations are only meaningful with the map on which they were made. */
    public record Observed(int edition, List<Observation> observations) {}

    public static byte[] positions(Positions p) {
        ByteBuffer b = ByteBuffer.allocate(9 + 16 * p.points.size()).put(VERSION).putLong(p.vehicle);
        for (HmmMatcher.Point q : p.points) b.putFloat((float) q.x()).putFloat((float) q.y()).putLong(q.atMillis());
        return b.array();
    }

    public static Positions positions(byte[] bytes) {
        ByteBuffer b = open(bytes);
        long vehicle = b.getLong();
        List<HmmMatcher.Point> l = new ArrayList<>(b.remaining() / 16);
        while (b.remaining() >= 16) l.add(new HmmMatcher.Point(b.getFloat(), b.getFloat(), b.getLong()));
        return new Positions(vehicle, l);
    }

    public static byte[] observations(String edition, List<Observation> list) {
        ByteBuffer b = ByteBuffer.allocate(5 + 28 * list.size()).put(VERSION).putInt(edition.hashCode());
        for (Observation o : list) b.putLong(o.vehicle()).putInt(o.edge()).putLong(o.fromMillis()).putFloat((float) o.metres()).putInt(o.millis());
        return b.array();
    }

    public static Observed observations(byte[] bytes) {
        ByteBuffer b = open(bytes);
        int edition = b.getInt();
        List<Observation> l = new ArrayList<>(b.remaining() / 28);
        while (b.remaining() >= 28) l.add(new Observation(b.getLong(), b.getInt(), b.getLong(), b.getFloat(), b.getInt()));
        return new Observed(edition, l);
    }

    public static byte[] speeds(RegionSpeeds s) {
        byte[] edition = s.edition().getBytes(StandardCharsets.UTF_8);
        ByteBuffer b = ByteBuffer.allocate(15 + edition.length + 6 * s.edges().length).put(VERSION).put((byte) s.region()).putLong(s.atMillis())
                .put((byte) edition.length).put(edition).putInt(s.edges().length);
        for (int e : s.edges()) b.putInt(e);
        return b.put(s.kmh()).put(s.vehicles()).array();
    }

    public static RegionSpeeds speeds(byte[] bytes) {
        ByteBuffer b = open(bytes);
        int region = b.get();
        long at = b.getLong();
        byte[] edition = new byte[b.get()];
        b.get(edition);
        int n = b.getInt();
        if (n < 0 || b.remaining() != 6L * n) throw new IllegalArgumentException("a damaged message");
        int[] edges = new int[n];
        for (int i = 0; i < n; i++) edges[i] = b.getInt();
        byte[] kmh = new byte[n], vehicles = new byte[n];
        b.get(kmh).get(vehicles);
        return new RegionSpeeds(region, new String(edition, StandardCharsets.UTF_8), at, edges, kmh, vehicles);
    }

    private static ByteBuffer open(byte[] bytes) {
        ByteBuffer b = ByteBuffer.wrap(bytes);
        if (bytes.length == 0 || b.get() != VERSION) throw new IllegalArgumentException("a message of an unknown version");
        return b;
    }
}
