package com.jkbootup.proximity.geo;

import java.util.ArrayList;
import java.util.List;

/**
 * Geohash: halve the longitude, then the latitude, and so on; write one bit for each halving; read the bits in groups of five as letters. Two
 * hashes with a long common beginning are close together. The opposite is not true, which is why a search must also open the neighbours.
 */
public final class Geohash {
    static final int MAX_LENGTH = 12;
    private static final String LETTERS = "0123456789bcdefghjkmnpqrstuvwxyz";     // no a, i, l, o: easily misread

    private Geohash() {}

    public static String encode(double lat, double lng, int length) {
        checkLength(length);
        long bits = bits(lat, lng) >>> 5 * (MAX_LENGTH - length);
        char[] out = new char[length];
        for (int i = length - 1; i >= 0; i--, bits >>>= 5) out[i] = LETTERS.charAt((int) (bits & 31));
        return new String(out);
    }

    public static GeoBox decode(String hash) {
        checkLength(hash.length());
        long bits = 0;
        for (char c : hash.toCharArray()) {
            int v = LETTERS.indexOf(c);
            if (v < 0) throw new IllegalArgumentException("not a geohash letter: " + c);
            bits = bits << 5 | v;
        }
        return box(bits, hash.length());
    }

    /** The cell itself and the cells around it: 9, or fewer at the edge of the map at a pole. Columns wrap at the 180th meridian. */
    public static List<String> withNeighbours(String hash) {
        GeoBox b = decode(hash);
        List<String> out = new ArrayList<>();
        for (long n : withNeighbours((b.south() + b.north()) / 2, (b.west() + b.east()) / 2, hash.length())) out.add(letters(n, hash.length()));
        return out;
    }

    private static String letters(long bits, int length) {
        char[] out = new char[length];
        for (int i = length - 1; i >= 0; i--, bits >>>= 5) out[i] = LETTERS.charAt((int) (bits & 31));
        return new String(out);
    }

    /** All 60 bits: 30 of longitude and 30 of latitude, alternating, longitude first. */
    static long bits(double lat, double lng) { return interleave(cellOf(lng, -180, 360, 30), cellOf(lat, -90, 180, 30)); }

    static int lngBits(int length) { return (5 * length + 1) / 2; }

    static int latBits(int length) { return 5 * length / 2; }

    static double heightDegrees(int length) { return 180.0 / (1L << latBits(length)); }

    static double widthDegrees(int length) { return 360.0 / (1L << lngBits(length)); }

    static List<Long> withNeighbours(double lat, double lng, int length) {
        long columns = 1L << lngBits(length), rows = 1L << latBits(length);
        long col = cellOf(lng, -180, 360, lngBits(length)), row = cellOf(lat, -90, 180, latBits(length));
        List<Long> out = new ArrayList<>(9);
        for (long r = Math.max(0, row - 1); r <= Math.min(rows - 1, row + 1); r++)
            for (long c = col - 1; c <= col + 1; c++) out.add(join(Math.floorMod(c, columns), r, length));
        return out;
    }

    static GeoBox box(long bits, int length) {
        // With an odd number of bits the last one is longitude, so the bits have to be read from the right side.
        boolean lngLast = (5 * length & 1) == 1;
        long lng = everySecondBit(lngLast ? bits : bits >>> 1), lat = everySecondBit(lngLast ? bits >>> 1 : bits);
        double w = widthDegrees(length), h = heightDegrees(length);
        return new GeoBox(-90 + lat * h, -180 + lng * w, -90 + (lat + 1) * h, -180 + (lng + 1) * w);
    }

    private static long join(long col, long row, int length) {
        return (5 * length & 1) == 1 ? spread(col) | spread(row) << 1 : spread(col) << 1 | spread(row);
    }

    private static long interleave(long lng, long lat) { return spread(lng) << 1 | spread(lat); }

    private static long cellOf(double value, double from, double span, int bits) {
        long cells = 1L << bits;
        return Math.clamp((long) Math.floor((value - from) / span * cells), 0, cells - 1);       // the last cell includes its upper edge
    }

    /** Puts a zero between every two bits: 1011 becomes 1000101. */
    private static long spread(long x) {
        x &= 0xFFFFFFFFL;
        x = (x | x << 16) & 0x0000FFFF0000FFFFL;
        x = (x | x << 8) & 0x00FF00FF00FF00FFL;
        x = (x | x << 4) & 0x0F0F0F0F0F0F0F0FL;
        x = (x | x << 2) & 0x3333333333333333L;
        return (x | x << 1) & 0x5555555555555555L;
    }

    private static long everySecondBit(long x) {
        x &= 0x5555555555555555L;
        x = (x | x >>> 1) & 0x3333333333333333L;
        x = (x | x >>> 2) & 0x0F0F0F0F0F0F0F0FL;
        x = (x | x >>> 4) & 0x00FF00FF00FF00FFL;
        x = (x | x >>> 8) & 0x0000FFFF0000FFFFL;
        return (x | x >>> 16) & 0xFFFFFFFFL;
    }

    private static void checkLength(int length) {
        if (length < 1 || length > MAX_LENGTH) throw new IllegalArgumentException("a geohash has 1 to 12 letters");
    }
}
