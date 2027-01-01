package com.jkbootup.proximity.geo;

import java.util.ArrayList;
import java.util.List;

/**
 * Cells on a cube around the Earth, numbered along a Hilbert curve: the idea behind Google's S2, written from scratch and not compatible with its
 * numbers.
 *
 * <p>Each point is projected onto one of 6 cube faces; a face is halved in both directions 30 times. The way down is written into a 64-bit
 * number: 3 bits for the face, 2 bits for each level, then a single 1 and zeros. The last 1 tells the level. Three properties follow:
 * <ul>
 *   <li>all points inside a cell have numbers in one unbroken range, so a sorted list or a B-tree is enough as an index;
 *   <li>the parent is found by clearing bits;
 *   <li>cells have nearly the same size everywhere on Earth, also at the poles, which a grid of degrees does not give.
 * </ul>
 * The numbers are compared as signed values. A face never mixes both signs, so the ranges stay unbroken.
 */
public final class Cell {
    public static final int MAX_LEVEL = 30;
    private static final long SIDE = 1L << MAX_LEVEL;                     // smallest cells along one side of a face

    private Cell() {}

    /** The smallest cell, about a centimetre wide, that holds the point. */
    public static long of(double lat, double lng) {
        double[] v = vector(lat, lng);
        int face = face(v);
        long i = step(squeeze(u(face, v))), j = step(squeeze(v(face, v)));
        return (long) face << 61 | hilbert(i, j) << 1 | 1;
    }

    public static long of(double lat, double lng, int level) { return parent(of(lat, lng), level); }

    public static int level(long cell) { return MAX_LEVEL - Long.numberOfTrailingZeros(cell) / 2; }

    public static long parent(long cell, int level) {
        if (level < 0 || level > level(cell)) throw new IllegalArgumentException("level " + level + " is not above this cell");
        long last = lastBit(level);
        return cell & -last | last;
    }

    static long child(long cell, int k) {
        long last = Long.lowestOneBit(cell) >>> 2;
        return cell - 3 * last + 2 * k * last;                            // the four children lie side by side on the curve
    }

    /** First and last number of any cell inside this one. */
    static long rangeMin(long cell) { return cell - (Long.lowestOneBit(cell) - 1); }

    static long rangeMax(long cell) { return cell + (Long.lowestOneBit(cell) - 1); }

    static long face(int face) { return (long) face << 61 | lastBit(0); }

    private static long lastBit(int level) { return 1L << 2 * (MAX_LEVEL - level); }

    /** The four corners in order around the cell. */
    public static List<LatLng> corners(long cell) {
        List<LatLng> out = new ArrayList<>(4);
        for (double[] c : cornerVectors(cell)) out.add(new LatLng(Math.toDegrees(Math.atan2(c[2], Math.hypot(c[0], c[1]))), Math.toDegrees(Math.atan2(c[1], c[0]))));
        return out;
    }

    // ---- the shape of a cell on the sphere ----

    /** The angle in radians between a point and the nearest spot of the cell; 0 when the cell holds the point. */
    static double angleTo(long cell, double[] p) {
        int face = (int) (cell >>> 61);
        double[] b = bounds(cell);
        if (holds(face, b, p)) return 0;
        double[][] c = cornerVectors(face, b);
        double best = Math.PI;
        for (int k = 0; k < 4; k++) best = Math.min(best, angleToArc(p, c[k], c[(k + 1) % 4]));
        return best;
    }

    /** The largest angle to a spot of the cell. The sides are great circles, so for a circle smaller than half the Earth it is at a corner. */
    static double farthestAngle(long cell, double[] p) {
        double worst = 0;
        for (double[] c : cornerVectors(cell)) worst = Math.max(worst, angle(p, c));
        return worst;
    }

    /** How a cell lies to a circle. */
    enum Relation { OUTSIDE, TOUCHES, INSIDE }

    /**
     * The same answers as {@link #angleTo} and {@link #farthestAngle} compared with the radius, but without a single sine or arc: a search asks this for
     * some forty cells. Two points are nearer than an angle exactly when the straight line between them is shorter than the chord of that angle.
     */
    static Relation relation(long cell, double[] p, double angle) {
        if (angle >= Math.PI / 2) return angleTo(cell, p) <= angle ? Relation.TOUCHES : Relation.OUTSIDE;      // half the Earth: rare, no need to be quick
        int face = (int) (cell >>> 61);
        double[] b = bounds(cell);
        double[][] c = cornerVectors(face, b);
        double half = Math.sin(angle / 2), chord = 4 * half * half;
        int near = 0;
        for (double[] k : c) if (squaredLine(p, k) <= chord) near++;
        if (near == 4) return Relation.INSIDE;
        if (near > 0 || holds(face, b, p) || sideWithin(c, p, Math.sin(angle))) return Relation.TOUCHES;
        return Relation.OUTSIDE;
    }

    /** Whether the whole circle lies in the cell: the centre does, and no side is nearer than the radius. */
    static boolean holdsCircle(long cell, double[] p, double angle) {
        int face = (int) (cell >>> 61);
        double[] b = bounds(cell);
        if (angle >= Math.PI / 4 || !holds(face, b, p)) return false;
        double[][] c = cornerVectors(face, b);
        double half = Math.sin(angle / 2), chord = 4 * half * half;
        for (double[] k : c) if (squaredLine(p, k) <= chord) return false;
        return !sideWithin(c, p, Math.sin(angle));
    }

    private static boolean holds(int face, double[] b, double[] p) {
        if (face(p) != face) return false;
        double s = squeeze(u(face, p)), t = squeeze(v(face, p));
        return s >= b[0] && s <= b[1] && t >= b[2] && t <= b[3];
    }

    /** Whether the point is straight beside one of the four sides and nearer to it than the angle whose sine is given. */
    private static boolean sideWithin(double[][] c, double[] p, double sine) {
        for (int k = 0; k < 4; k++) {
            double[] a = c[k], b = c[k + 1 & 3], n = cross(a, b);
            double d = dot(p, n);
            if (d * d <= sine * sine * dot(n, n) && dot(p, cross(n, a)) > 0 && dot(p, cross(b, n)) > 0) return true;
        }
        return false;
    }

    private static double squaredLine(double[] a, double[] b) {
        double x = a[0] - b[0], y = a[1] - b[1], z = a[2] - b[2];
        return x * x + y * y + z * z;
    }

    static double angle(double[] a, double[] b) {
        double[] n = cross(a, b);
        return Math.atan2(Math.sqrt(dot(n, n)), dot(a, b));               // exact for small angles, where acos loses half its digits
    }

    private static double angleToArc(double[] p, double[] a, double[] b) {
        double[] n = cross(a, b);
        if (dot(p, cross(n, a)) > 0 && dot(p, cross(b, n)) > 0)           // straight above the side, not beyond one of its ends
            return Math.asin(Math.min(1, Math.abs(dot(p, n)) / Math.sqrt(dot(n, n))));
        return Math.min(angle(p, a), angle(p, b));
    }

    static double[] vector(double lat, double lng) {
        double p = Math.toRadians(lat), l = Math.toRadians(lng), c = Math.cos(p);
        return new double[] {c * Math.cos(l), c * Math.sin(l), Math.sin(p)};
    }

    private static double[][] cornerVectors(long cell) { return cornerVectors((int) (cell >>> 61), bounds(cell)); }

    private static double[][] cornerVectors(int face, double[] b) {
        return new double[][] {onFace(face, b[0], b[2]), onFace(face, b[1], b[2]), onFace(face, b[1], b[3]), onFace(face, b[0], b[3])};
    }

    /** Lowest and highest s, then lowest and highest t, each between 0 and 1. Only the digits down to the cell's own level are walked. */
    private static double[] bounds(long cell) {
        int level = level(cell);
        long[] ij = unhilbert((cell & (1L << 61) - 1) >>> 1 + 2 * (MAX_LEVEL - level), level);
        double side = 1.0 / (1L << level);
        return new double[] {ij[0] * side, (ij[0] + 1) * side, ij[1] * side, (ij[1] + 1) * side};
    }

    // ---- cube faces: 0, 1, 2 look along +x, +y, +z and 3, 4, 5 along -x, -y, -z ----

    private static int face(double[] v) {
        int axis = 0;
        if (Math.abs(v[1]) > Math.abs(v[axis])) axis = 1;
        if (Math.abs(v[2]) > Math.abs(v[axis])) axis = 2;
        return v[axis] < 0 ? axis + 3 : axis;
    }

    private static double u(int face, double[] v) { return v[(face + 1) % 3] / Math.abs(v[face % 3]); }

    private static double v(int face, double[] v) { return v[(face + 2) % 3] / Math.abs(v[face % 3]); }

    private static double[] onFace(int face, double s, double t) {
        double[] v = new double[3];
        v[face % 3] = face < 3 ? 1 : -1;
        v[(face + 1) % 3] = stretch(s);
        v[(face + 2) % 3] = stretch(t);
        double length = Math.sqrt(dot(v, v));
        return new double[] {v[0] / length, v[1] / length, v[2] / length};
    }

    /**
     * A flat face seen from the centre of the Earth is squashed: equal steps in its middle cover more ground than at its edge. This quadratic
     * curve evens them out. Without it the largest cell of a level has 5.2 times the area of the smallest, with it about 2.1 times.
     */
    private static double squeeze(double u) { return u >= 0 ? 0.5 * Math.sqrt(1 + 3 * u) : 1 - 0.5 * Math.sqrt(1 - 3 * u); }

    private static double stretch(double s) { return s >= 0.5 ? (4 * s * s - 1) / 3 : (1 - 4 * (1 - s) * (1 - s)) / 3; }

    private static long step(double s) { return Math.clamp((long) Math.floor(s * SIDE), 0, SIDE - 1); }

    // ---- the Hilbert curve: a path through all squares on which neighbours on the path are neighbours on the map ----

    private static long hilbert(long i, long j) {
        long d = 0;
        for (long s = SIDE >>> 1; s > 0; s >>>= 1) {
            int ri = (i & s) != 0 ? 1 : 0, rj = (j & s) != 0 ? 1 : 0;
            d = d << 2 | 3 * ri ^ rj;
            if (rj == 0) {                                                // the curve inside this quarter is turned: turn the coordinates
                if (ri == 1) { i = ~i; j = ~j; }
                long swap = i; i = j; j = swap;
            }
        }
        return d;
    }

    /** The way back, from the largest square down to the smallest, undoing the turns afterwards. */
    private static long[] unhilbert(long d, int levels) {
        long i = 0, j = 0;
        for (long s = 1, end = 1L << levels; s < end; s <<= 1, d >>>= 2) {
            long ri = 1 & d >>> 1, rj = 1 & (d ^ ri);
            if (rj == 0) {
                if (ri == 1) { i = s - 1 - i; j = s - 1 - j; }
                long swap = i; i = j; j = swap;
            }
            i += s * ri;
            j += s * rj;
        }
        return new long[] {i, j};
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
}
