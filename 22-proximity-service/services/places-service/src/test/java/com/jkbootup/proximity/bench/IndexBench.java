package com.jkbootup.proximity.bench;

import com.jkbootup.proximity.geo.Answer;
import com.jkbootup.proximity.geo.CellIndex;
import com.jkbootup.proximity.geo.Cell;
import com.jkbootup.proximity.geo.Geohash;
import com.jkbootup.proximity.geo.GeohashIndex;
import com.jkbootup.proximity.geo.LatLng;
import com.jkbootup.proximity.geo.Point;
import com.jkbootup.proximity.geo.QuadtreeIndex;
import com.jkbootup.proximity.geo.Query;
import com.jkbootup.proximity.geo.ScanIndex;
import com.jkbootup.proximity.geo.SpatialIndex;
import com.jkbootup.proximity.world.World;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Asks every index the same questions about the same world and prints Markdown tables. With the address of a PostGIS database as argument it asks that one instead. Counts (cells, candidates, hit rates) are the same on
 * every computer; times are not. "CPU" is the processor time of a search on average: unlike the median and the 99th percentile of the clock, it does
 * not grow when other programs want the processor too. One thread, warmed up. Not a replacement for JMH, but the
 * differences that matter here are factors, not percents.
 */
public final class IndexBench {
    private static final int PLACES = 200_000, WARM = 2_000, ASKED = 400;
    private static final long SEED = 22;

    private record Case(String name, World.Region region, double radius) {}

    private static final List<Case> CASES = List.of(new Case("dense city, 500 m", World.VELMORA, 500), new Case("dense city, 2 km", World.VELMORA, 2_000),
        new Case("dense city, 10 km", World.VELMORA, 10_000), new Case("town, 2 km", World.TARNWICK, 2_000), new Case("desert, 10 km", World.SAHL_EMPTY, 10_000),
        new Case("180th meridian, 2 km", World.LANTERN_REACH, 2_000), new Case("near the pole, 2 km", World.FROSTHOLM, 2_000));

    private static final ThreadMXBean CPU = ManagementFactory.getThreadMXBean();
    private static volatile long sink;

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        List<Point> points = new ArrayList<>(PLACES);
        World.generate(PLACES, SEED, s -> points.add(new Point(points.size() + 1, s.lat(), s.lng(), World.CATEGORIES.indexOf(s.category()), 1)));

        List<Supplier<SpatialIndex>> kinds = List.of(ScanIndex::new, GeohashIndex::new, QuadtreeIndex::new, CellIndex::new);
        if (args.length > 0) { database(args[0], fill(new CellIndex(), points)); return; }
        for (var kind : kinds) fill(kind.get(), points);                  // warm-up of the insertion code
        System.out.printf("%n### Building and moving (%,d places)%n%n| Index | build ms | bytes per place beside the point itself | moves per second |%n|---|---:|---:|---:|%n", PLACES);
        List<SpatialIndex> built = new ArrayList<>();
        for (var kind : kinds) {
            long before = used(), t = System.nanoTime();
            SpatialIndex index = fill(kind.get(), points);
            double ms = (System.nanoTime() - t) / 1e6;
            long bytes = (used() - before) / PLACES;
            System.out.printf("| %s | %.0f | %d | %,.0f |%n", index.name(), ms, bytes, moves(index, points));
            built.add(index);
        }

        for (boolean nearest : new boolean[] {false, true}) {
            System.out.printf("%n### %s%n%n| Question | Index | matched | cells opened | points checked | checked per match | CPU µs | p50 µs | p99 µs |%n|---|---|---:|---:|---:|---:|---:|---:|---:|%n",
                nearest ? "The 20 nearest, at most 50 km away" : "All within a radius, best 20 returned");
            for (Case c : CASES) {
                if (nearest && c.radius() != 2_000 && c.region() != World.SAHL_EMPTY) continue;
                for (SpatialIndex index : built) row(c, index, nearest);
            }
        }

        System.out.printf("%n### Dials: dense city, 2 km%n%n| Setting | cells opened | points checked | checked per match | CPU µs |%n|---|---:|---:|---:|---:|%n");
        Case city = CASES.get(1);
        for (int budget : new int[] {6, 8, 16, 32, 64}) dial("cells, at most " + budget + " per cover", fill(new CellIndex(budget), points), city);
        for (int capacity : new int[] {16, 64, 256}) dial("quadtree, " + capacity + " points per leaf", fill(new QuadtreeIndex(capacity), points), city);

        cacheKeys();
    }

    private static SpatialIndex fill(SpatialIndex index, List<Point> points) { points.forEach(index::put); return index; }

    private static long used() {
        for (int i = 0; i < 3; i++) System.gc();
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }

    private static double moves(SpatialIndex index, List<Point> points) {
        Random r = new Random(1);
        int n = 200_000;
        long t = System.nanoTime();
        for (int i = 0; i < n; i++) {
            Point p = points.get(r.nextInt(points.size()));
            index.put(new Point(p.id(), Math.clamp(p.lat() + r.nextDouble() * 0.002 - 0.001, -90, 90), p.lng(), p.tag(), 1));
        }
        double seconds = (System.nanoTime() - t) / 1e9;
        points.forEach(index::put);                                       // everybody back home, so that the questions meet the same world
        return n / seconds;
    }

    private record Measured(double matched, double cells, double candidates, double cpu, double p50, double p99) {}

    private static Measured measure(Case c, int asked, Function<Query, Answer> ask) {
        Random r = new Random(33);
        List<Query> questions = new ArrayList<>();
        for (int i = 0; i < asked; i++) questions.add(new Query(World.around(c.region(), r), c.radius(), 20, Query.ANY));
        for (int i = 0; i < (asked < 100 ? asked : WARM); i++) sink += ask.apply(questions.get(i % asked)).matched();
        long[] nanos = new long[asked];
        double matched = 0, cells = 0, candidates = 0;
        long cpu = CPU.getCurrentThreadCpuTime();
        for (int i = 0; i < asked; i++) {
            long t = System.nanoTime();
            Answer a = ask.apply(questions.get(i));
            nanos[i] = System.nanoTime() - t;
            matched += a.matched(); cells += a.cells(); candidates += a.candidates();
        }
        cpu = CPU.getCurrentThreadCpuTime() - cpu;
        Arrays.sort(nanos);
        return new Measured(matched / asked, cells / asked, candidates / asked, cpu / 1e3 / asked, nanos[asked / 2] / 1e3, nanos[asked * 99 / 100] / 1e3);
    }

    private static void row(Case c, SpatialIndex index, boolean nearest) {
        Case asked = nearest ? new Case(c.region().name(), c.region(), 50_000) : c;
        Measured m = measure(asked, index instanceof ScanIndex ? 10 : ASKED, nearest ? index::nearest : index::within);
        System.out.printf("| %s | %s | %.1f | %.1f | %.0f | %s | %.1f | %.1f | %.1f |%n", asked.name(), index.name(), m.matched(), m.cells(), m.candidates(), ratio(m), m.cpu(), m.p50(), m.p99());
    }

    private static String ratio(Measured m) { return m.matched() < 0.5 ? "–" : String.format("%.1f", m.candidates() / m.matched()); }

    private static void dial(String name, SpatialIndex index, Case c) {
        Measured m = measure(c, ASKED, index::within);
        System.out.printf("| %s | %.1f | %.0f | %s | %.1f |%n", name, m.cells(), m.candidates(), ratio(m), m.cpu());
    }

    /**
     * 100,000 people in the dense city search within 2 km during the life of one cache entry. How often has somebody asked with the same key? A
     * key that stands for a whole cell must hold the answer for the circle grown by the cell's diagonal, so a larger cell hits more often but
     * returns more to filter.
     */
    private static void cacheKeys() {
        System.out.printf("%n### Cache keys for search results: 100,000 searches, 2 km, dense city%n%n| Key | different keys | hit rate | area to fetch, compared with the circle |%n|---|---:|---:|---:|%n");
        record Key(String name, Function<LatLng, Object> of, double diagonal) {}
        double lat = World.VELMORA.centre().lat();
        for (Key k : List.of(new Key("exact position", p -> p, 0), new Key("rounded to 4 decimals", p -> List.of(Math.round(p.lat() * 1e4), Math.round(p.lng() * 1e4)), 13.4),
                new Key("cell of level 16", p -> Cell.of(p.lat(), p.lng(), 16), diagonal(Cell.corners(Cell.of(lat, 11.6, 16)))),
                new Key("cell of level 14", p -> Cell.of(p.lat(), p.lng(), 14), diagonal(Cell.corners(Cell.of(lat, 11.6, 14)))),
                new Key("cell of level 12", p -> Cell.of(p.lat(), p.lng(), 12), diagonal(Cell.corners(Cell.of(lat, 11.6, 12)))))) {
            Random r = new Random(44);
            Set<Object> seen = new HashSet<>();
            int hits = 0, n = 100_000;
            for (int i = 0; i < n; i++) if (!seen.add(k.of().apply(World.around(World.VELMORA, r)))) hits++;
            System.out.printf("| %s | %,d | %.1f %% | %.2f× |%n", k.name(), seen.size(), 100.0 * hits / n, Math.pow((2_000 + k.diagonal()) / 2_000, 2));
        }
    }

    private static double diagonal(List<LatLng> corners) {
        return Math.max(com.jkbootup.proximity.geo.Sphere.distance(corners.get(0), corners.get(2)), com.jkbootup.proximity.geo.Sphere.distance(corners.get(1), corners.get(3)));
    }

    // ---- the same questions to PostgreSQL ----

    private static void database(String url, SpatialIndex judge) throws SQLException {
        try (Connection db = DriverManager.getConnection(url, "places", "places"); Statement s = db.createStatement()) {
            s.execute("DROP SCHEMA IF EXISTS bench CASCADE; CREATE SCHEMA bench");
            s.execute("CREATE TABLE bench.p (id bigint PRIMARY KEY, lat float8, lng float8, location geography(Point, 4326), geohash text COLLATE \"C\")");
            try (PreparedStatement in = db.prepareStatement("INSERT INTO bench.p SELECT i, a, o, ST_SetSRID(ST_MakePoint(o, a), 4326)::geography, ST_GeoHash(ST_SetSRID(ST_MakePoint(o, a), 4326), 12) FROM unnest(?::bigint[], ?::float8[], ?::float8[]) AS t(i, a, o)")) {
                List<Double> lat = new ArrayList<>(), lng = new ArrayList<>();
                List<Long> id = new ArrayList<>();
                for (long i = 1; i <= PLACES; i++) { Point p = judge.get(i); id.add(i); lat.add(p.lat()); lng.add(p.lng()); }
                in.setArray(1, db.createArrayOf("bigint", id.toArray()));
                in.setArray(2, db.createArrayOf("float8", lat.toArray()));
                in.setArray(3, db.createArrayOf("float8", lng.toArray()));
                in.executeUpdate();
            }
            System.out.printf("%n### In PostgreSQL%n%n| Index | build ms | size on disk MB |%n|---|---:|---:|%n");
            build(s, "GiST on geography", "gist_i", "CREATE INDEX gist_i ON bench.p USING gist (location)");
            build(s, "B-tree on (lat, lng)", "latlng_i", "CREATE INDEX latlng_i ON bench.p (lat, lng)");
            build(s, "B-tree on geohash text", "hash_i", "CREATE INDEX hash_i ON bench.p (geohash)");
            s.execute("ANALYZE bench.p");
            System.out.printf("%n| Question | Way | matched | p50 µs | p99 µs |%n|---|---|---:|---:|---:|%n");
            String distance = "2 * 6371008.7714 * asin(least(1, sqrt(sin(radians(lat - ?) / 2) ^ 2 + cos(radians(?)) * cos(radians(lat)) * sin(radians(lng - ?) / 2) ^ 2)))";
            for (Case c : List.of(CASES.get(0), CASES.get(1), CASES.get(2), CASES.get(4))) {
                try (PreparedStatement gist = db.prepareStatement("SELECT id, count(*) OVER () FROM bench.p, (SELECT ST_SetSRID(ST_MakePoint(?, ?), 4326)::geography AS c) q WHERE ST_DWithin(location, c, ?, false) ORDER BY ST_Distance(location, c, false), id LIMIT 20");
                     PreparedStatement box = db.prepareStatement("SELECT id, count(*) OVER () FROM (SELECT id, " + distance + " AS d FROM bench.p WHERE lat BETWEEN ? AND ? AND lng BETWEEN ? AND ?) x WHERE d <= ? ORDER BY d, id LIMIT 20");
                     PreparedStatement hash = db.prepareStatement("SELECT id, count(*) OVER () FROM (SELECT id, " + distance + " AS d FROM bench.p, unnest(?::text[]) AS h WHERE geohash >= h AND geohash < h || '~') x WHERE d <= ? ORDER BY d, id LIMIT 20")) {
                    dbRow(c, "GiST, ST_DWithin", judge, q -> run(gist, q.centre().lng(), q.centre().lat(), q.radius()));
                    dbRow(c, "B-tree on (lat, lng), box", judge, q -> {
                        double lat = q.centre().lat(), lng = q.centre().lng(), a = Math.toDegrees(q.radius() / 6_371_008.7714) + 1e-9, o = Math.toDegrees(Math.asin(Math.sin(Math.toRadians(a)) / Math.cos(Math.toRadians(lat)))) + 1e-9;
                        return run(box, lat, lat, lng, lat - a, lat + a, lng - o, lng + o, q.radius());
                    });
                    dbRow(c, "B-tree on geohash, 9 prefixes", judge, q -> {
                        double lat = q.centre().lat(), lng = q.centre().lng();
                        int n = q.radius() <= 500 ? 6 : q.radius() <= 3_000 ? 5 : 4;           // at 48 degrees north, by the rule of GeohashIndex
                        return run(hash, lat, lat, lng, Geohash.withNeighbours(Geohash.encode(lat, lng, n)).toArray(), q.radius());
                    });
                }
            }
            s.execute("DROP SCHEMA bench CASCADE");
        }
    }

    private static void build(Statement s, String name, String index, String sql) throws SQLException {
        long t = System.nanoTime();
        s.execute(sql);
        double ms = (System.nanoTime() - t) / 1e6;
        try (ResultSet r = s.executeQuery("SELECT pg_relation_size('bench." + index + "') / 1048576.0")) {
            r.next();
            System.out.printf("| %s | %.0f | %.1f |%n", name, ms, r.getDouble(1));
        }
    }

    private static Answer run(PreparedStatement s, Object... args) {
        try {
            for (int i = 0; i < args.length; i++)
                if (args[i] instanceof Object[] a) s.setArray(i + 1, s.getConnection().createArrayOf("text", a)); else s.setObject(i + 1, args[i]);
            int matched = 0;
            try (ResultSet r = s.executeQuery()) { while (r.next()) matched = r.getInt(2); }
            return new Answer(List.of(), matched, 0, 0);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void dbRow(Case c, String way, SpatialIndex judge, Function<Query, Answer> ask) {
        int asked = c.radius() > 5_000 && c.region() == World.VELMORA ? 60 : 300;      // 69,000 places match there; more questions would take many minutes
        Measured m = measure(c, asked, ask);
        double right = measure(c, asked, judge::within).matched();
        System.out.printf("| %s | %s | %.1f%s | %.0f | %.0f |%n", c.name(), way, m.matched(), Math.abs(right - m.matched()) < 1e-9 ? "" : " (the cell index says " + right + ")", m.p50(), m.p99());
    }
}
