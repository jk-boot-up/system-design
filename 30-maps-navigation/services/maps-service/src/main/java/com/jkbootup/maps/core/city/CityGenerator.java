package com.jkbootup.maps.core.city;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Draws a city from a seed: the same seed and size give the same streets, names and ids on every computer, so nodes need not exchange the map.
 *
 * It starts from a square lattice of junctions and bends it towards a disc, so rows become curved rings. Every tenth line is an arterial,
 * two lines each way are motorways that meet only arterials, a river cuts the city in two and is crossed by a few bridges, and parks and a
 * lake remove the small streets. Those are the features that make routing hard: a hierarchy of roads, and bottlenecks.
 */
public final class CityGenerator {
    public static final int DEFAULT_SIZE = 200;
    public static final long DEFAULT_SEED = 20_260;
    private static final int GENERATOR_VERSION = 1;
    private static final double SPACING = 100;

    private final int size;
    private final long seed;
    private final Random random;
    private final double[] phase = new double[8];
    private final double riverPhase;
    private final Set<String> usedNames = new HashSet<>();

    private CityGenerator(int size, long seed) {
        this.size = size;
        this.seed = seed;
        this.random = new Random(seed);
        for (int i = 0; i < phase.length; i++) phase[i] = random.nextDouble() * Math.PI * 2;
        this.riverPhase = random.nextDouble() * Math.PI * 2;
    }

    public static City generate() { return generate(DEFAULT_SIZE, DEFAULT_SEED); }

    public static City generate(int size, long seed) {
        if (size < 40) throw new IllegalArgumentException("a city needs at least 40 lines");
        return new CityGenerator(size, seed).build();
    }

    private record Ellipse(double ci, double cj, double ri, double rj, String kind) {
        boolean contains(double i, double j) {
            double a = (i - ci) / ri, b = (j - cj) / rj;
            return a * a + b * b < 1;
        }
    }

    private City build() {
        String cityName = word(2) + " Haven";
        Projection projection = new Projection(12.0, -38.0);     // open ocean: nobody can mistake it for a real place
        int motorwayA = lineOfClass(0.2), motorwayB = lineOfClass(0.8);
        RoadClass[] lineClass = new RoadClass[size];
        for (int k = 0; k < size; k++)
            lineClass[k] = k == motorwayA || k == motorwayB ? RoadClass.MOTORWAY : k % 10 == 5 ? RoadClass.ARTERIAL : k % 10 == 0 ? RoadClass.COLLECTOR : RoadClass.LOCAL;

        List<Ellipse> shapes = new ArrayList<>();
        shapes.add(new Ellipse(size * 0.70, size * 0.30, size * 0.055, size * 0.04, "water"));
        double[][] parks = {{0.60, 0.62}, {0.25, 0.70}, {0.28, 0.27}, {0.72, 0.78}, {0.55, 0.15}, {0.87, 0.52}};
        for (double[] p : parks)
            shapes.add(new Ellipse(size * p[0], size * p[1], size * (0.025 + random.nextDouble() * 0.03), size * (0.02 + random.nextDouble() * 0.025), "park"));

        // Junctions: which lattice points exist.
        int[] id = new int[size * size];
        Arrays.fill(id, -1);
        float[] x = new float[size * size], y = new float[size * size];
        int n = 0;
        for (int j = 0; j < size; j++)
            for (int i = 0; i < size; i++) {
                double[] p = position(i, j);
                double jitter = lineClass[i] == RoadClass.LOCAL && lineClass[j] == RoadClass.LOCAL ? 11 : 3;
                double jx = (random.nextDouble() - 0.5) * 2 * jitter, jy = (random.nextDouble() - 0.5) * 2 * jitter;
                boolean minor = lineClass[i].ordinal() > 1 && lineClass[j].ordinal() > 1;
                boolean exists = Math.abs(i - river(j)) > 1.1;
                for (Ellipse s : shapes) if (s.contains(i, j) && (minor || s.kind.equals("water"))) exists = false;
                if (!exists) continue;
                id[j * size + i] = n;
                x[n] = (float) (p[0] + jx);
                y[n++] = (float) (p[1] + jy);
            }

        List<String> names = new ArrayList<>();
        List<int[]> roads = new ArrayList<>();      // from, to, class, name
        List<int[]> bridgeEnds = new ArrayList<>();
        for (int line = 0; line < size; line++) {
            layLine(line, true, lineClass, id, names, roads, bridgeEnds);
            layLine(line, false, lineClass, id, names, roads, null);
        }
        return finish(cityName, projection, n, x, y, roads, names, bridgeEnds, shapes);
    }

    /** Lays one row (or column) of streets; it is cut into named streets, and into separate streets where it meets a gap. */
    private void layLine(int line, boolean row, RoadClass[] lineClass, int[] id, List<String> names, List<int[]> roads, List<int[]> bridgeEnds) {
        RoadClass c = lineClass[line];
        boolean oneWay = c == RoadClass.LOCAL && random.nextInt(100) < 22, forward = random.nextBoolean();
        int name = -1, left = 0;
        for (int k = 0; k + 1 < size; k++) {
            if (left-- <= 0) {
                name = names.size();
                names.add(streetName(c, row));
                left = c == RoadClass.MOTORWAY ? size : 18 + random.nextInt(c == RoadClass.LOCAL ? 25 : 60);
            }
            int a = at(id, line, k, row), b = at(id, line, k + 1, row);
            if (a < 0) continue;
            if (b < 0) {
                // The far bank: important rows cross the river, everything else ends at the water.
                boolean bridge = row && Math.abs(k - river(line)) < 4 && (c == RoadClass.MOTORWAY || line % 20 == 15);
                if (!bridge) continue;
                int far = k + 1;
                while (far < size && at(id, line, far, true) < 0) far++;
                if (far == size || far - k > 8) continue;
                int bridgeName = names.size();
                names.add(unique(2, " Bridge"));
                int cls = Math.min(c.ordinal(), RoadClass.ARTERIAL.ordinal()), end = at(id, line, far, true);
                roads.add(new int[] {a, end, cls, bridgeName});
                roads.add(new int[] {end, a, cls, bridgeName});
                bridgeEnds.add(new int[] {a, end, bridgeName});
                continue;
            }
            // A motorway is met only by arterials: other streets stop short of it, as they would at an embankment.
            RoadClass crossA = lineClass[k], crossB = lineClass[k + 1];
            if (c.ordinal() > 1 && (crossA == RoadClass.MOTORWAY || crossB == RoadClass.MOTORWAY)) continue;
            if (c == RoadClass.LOCAL && random.nextInt(100) < 10) continue;
            if (!oneWay || forward) roads.add(new int[] {a, b, c.ordinal(), name});
            if (!oneWay || !forward) roads.add(new int[] {b, a, c.ordinal(), name});
        }
    }

    private int at(int[] id, int line, int k, boolean row) { return row ? id[line * size + k] : id[k * size + line]; }

    /** Keeps the junctions from which the centre can be reached and which can be reached from it, so a route always exists. */
    private City finish(String cityName, Projection projection, int n, float[] x, float[] y, List<int[]> roads, List<String> names, List<int[]> bridgeEnds, List<Ellipse> shapes) {
        int[] f = roads.stream().mapToInt(r -> r[0]).toArray(), t = roads.stream().mapToInt(r -> r[1]).toArray();
        int start = 0;
        double best = Double.MAX_VALUE;
        for (int e = 0; e < f.length; e++) {
            double d = Math.hypot(x[f[e]], y[f[e]]);
            if (roads.get(e)[2] == RoadClass.ARTERIAL.ordinal() && d < best) { best = d; start = f[e]; }
        }
        boolean[] out = reach(n, f, t, start), in = reach(n, t, f, start);
        int[] renamed = new int[n];
        int kept = 0;
        for (int v = 0; v < n; v++) renamed[v] = out[v] && in[v] ? kept++ : -1;
        float[] kx = new float[kept], ky = new float[kept];
        for (int v = 0; v < n; v++) if (renamed[v] >= 0) { kx[renamed[v]] = x[v]; ky[renamed[v]] = y[v]; }
        List<int[]> r = roads.stream().filter(e -> renamed[e[0]] >= 0 && renamed[e[1]] >= 0).toList();
        byte[] cls = new byte[r.size()];
        for (int e = 0; e < cls.length; e++) cls[e] = (byte) r.get(e)[2];
        RoadGraph g = new RoadGraph(kx, ky, r.stream().mapToInt(e -> renamed[e[0]]).toArray(), r.stream().mapToInt(e -> renamed[e[1]]).toArray(),
                cls, r.stream().mapToInt(e -> e[3]).toArray(), names.toArray(String[]::new), projection);

        List<City.Bridge> bridges = new ArrayList<>();
        for (int[] b : bridgeEnds) {
            int a = renamed[b[0]], c = renamed[b[1]];
            if (a >= 0 && c >= 0) bridges.add(new City.Bridge(names.get(b[2]), g.find(a, c), g.find(c, a)));
        }
        List<City.Area> areas = new ArrayList<>();
        areas.add(new City.Area("water", word(2) + " River", riverOutline()));
        for (Ellipse s : shapes) {
            float[] o = new float[96];
            for (int k = 0; k < 48; k++) {
                double a = Math.PI * 2 * k / 48, wobble = 0.93 + 0.05 * Math.sin(3 * a + s.ci);
                double[] p = position(s.ci + s.ri * wobble * Math.cos(a), s.cj + s.rj * wobble * Math.sin(a));
                o[2 * k] = (float) p[0];
                o[2 * k + 1] = (float) p[1];
            }
            areas.add(new City.Area(s.kind, word(2) + (s.kind.equals("park") ? " Park" : " Lake"), o));
        }
        String edition = "%s-%d-%d-v%d".formatted(cityName.toLowerCase().replaceAll("[^a-z]", ""), size, seed, GENERATOR_VERSION);
        return new City(cityName, edition, g, areas, places(g), bridges);
    }

    private List<City.Place> places(RoadGraph g) {
        List<City.Place> places = new ArrayList<>();
        Object[][] landmarks = {{"Central Station", "station", 0.53, 0.49}, {"Old Harbour", "harbour", 0.33, 0.56}, {"City Airport", "airport", 0.93, 0.13},
                {"University", "university", 0.17, 0.83}, {"General Hospital", "hospital", 0.62, 0.72}, {"Exhibition Hall", "hall", 0.80, 0.38}, {"Stadium", "stadium", 0.13, 0.22}};
        for (Object[] l : landmarks) {
            double[] p = position(size * (double) l[2], size * (double) l[3]);
            places.add(new City.Place((String) l[0], (String) l[1], g.nearestNode(p[0], p[1])));
        }
        for (int a = 0; a < 4; a++)
            for (int b = 0; b < 4; b++) {
                double[] p = position(size * (0.12 + a * 0.25 + random.nextDouble() * 0.06), size * (0.12 + b * 0.25 + random.nextDouble() * 0.06));
                places.add(new City.Place(unique(2, random.nextBoolean() ? "" : " Quarter"), "district", g.nearestNode(p[0], p[1])));
            }
        return places;
    }

    private static boolean[] reach(int n, int[] f, int[] t, int start) {
        int[] head = new int[n + 1], next, edge = new int[f.length];
        for (int a : f) head[a + 1]++;
        for (int v = 0; v < n; v++) head[v + 1] += head[v];
        next = Arrays.copyOf(head, n);
        for (int e = 0; e < f.length; e++) edge[next[f[e]]++] = t[e];
        boolean[] seen = new boolean[n];
        int[] queue = new int[n];
        int size = 1;
        queue[0] = start;
        seen[start] = true;
        for (int q = 0; q < size; q++)
            for (int k = head[queue[q]]; k < head[queue[q] + 1]; k++)
                if (!seen[edge[k]]) { seen[edge[k]] = true; queue[size++] = edge[k]; }
        return seen;
    }

    /** The arterial line nearest to a share of the city's width. */
    private int lineOfClass(double share) { return (int) Math.round((share * size - 5) / 10) * 10 + 5; }

    /** Where the river crosses row j, in columns. */
    private double river(double j) {
        double t = j / size;
        return size * (0.42 + 0.06 * Math.sin(t * 5.2 + riverPhase) + 0.018 * Math.sin(t * 17 + riverPhase * 2));
    }

    private float[] riverOutline() {
        int steps = size;
        float[] o = new float[4 * (steps + 1)];
        for (int k = 0; k <= steps; k++) {
            double j = -3 + (size + 6.0) * k / steps;
            double[] west = position(river(j) - 0.75, j), east = position(river(j) + 0.75, j);
            o[2 * k] = (float) west[0];
            o[2 * k + 1] = (float) west[1];
            o[o.length - 2 - 2 * k] = (float) east[0];
            o[o.length - 1 - 2 * k] = (float) east[1];
        }
        return o;
    }

    /** Lattice coordinates to metres: a square bent towards a disc, tighter in the middle, with slow waves so that no line is straight. */
    private double[] position(double i, double j) {
        double u = 2 * i / (size - 1) - 1, v = 2 * j / (size - 1) - 1;
        double du = u * Math.sqrt(Math.max(0, 1 - v * v / 2)), dv = v * Math.sqrt(Math.max(0, 1 - u * u / 2));
        double a = 0.35 * u + 0.65 * du, b = 0.35 * v + 0.65 * dv;
        double tighter = Math.pow(Math.max(1e-3, Math.hypot(a, b)), 0.13);
        a = a * tighter + 0.012 * Math.sin(5 * v + phase[0]) + 0.006 * Math.sin(11 * v + 3 * u + phase[1]);
        b = b * tighter + 0.012 * Math.sin(5 * u + phase[2]) + 0.006 * Math.sin(11 * u - 3 * v + phase[3]);
        double half = size * SPACING / 2;
        return new double[] {a * half, b * half};
    }

    // ---------- names ----------
    private static final String[] START = {"Bel", "Cor", "Dra", "El", "Fen", "Gal", "Hol", "Is", "Jor", "Kel", "Lum", "Mar", "Nor", "Or", "Pel", "Quen", "Ros", "Sil", "Tam", "Ul", "Ver", "Wil", "Yar", "Zan"};
    private static final String[] MIDDLE = {"a", "e", "i", "o", "an", "er", "in", "ol", "ar", "en"};
    private static final String[] END = {"bury", "dale", "field", "ford", "gate", "ham", "ley", "mere", "mont", "ridge", "stead", "ton", "vale", "wick", "worth", "by"};

    private String word(int parts) {
        return START[random.nextInt(START.length)] + (parts > 2 || random.nextBoolean() ? MIDDLE[random.nextInt(MIDDLE.length)] : "") + END[random.nextInt(END.length)];
    }

    private String unique(int parts, String suffix) {
        for (int k = 0; ; k++) {
            String s = word(k > 20 ? 3 : parts) + suffix;
            if (usedNames.add(s)) return s;
            if (k > 60 && usedNames.add(s = word(3) + " " + word(2) + suffix)) return s;
        }
    }

    private String streetName(RoadClass c, boolean row) {
        String[] suffix = switch (c) {
            case MOTORWAY -> new String[] {" Motorway"};
            case ARTERIAL -> new String[] {" Avenue", " Boulevard"};
            case COLLECTOR -> new String[] {" Road", " Parade"};
            case LOCAL -> row ? new String[] {" Street", " Row"} : new String[] {" Lane", " Walk"};
        };
        return unique(2, suffix[random.nextInt(suffix.length)]);
    }
}
