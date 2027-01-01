package com.jkbootup.maps.core.tile;

import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.Projection;
import com.jkbootup.maps.core.city.RoadClass;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.traffic.LiveSpeeds;

import java.util.ArrayList;
import java.util.List;

/**
 * Makes vector tiles from the city. The world is a square in web Mercator projection that is cut into 2^z by 2^z tiles at zoom z. Far
 * views leave out small streets and bends that would be smaller than a pixel. Immutable after construction, so any thread may build tiles.
 */
public final class TileBuilder {
    public static final int MIN_ZOOM = 10, MAX_ZOOM = 16;
    /** Lines are kept a little beyond the edge, so that thick strokes of neighbouring tiles meet. */
    private static final int BUFFER = 80;

    private record Street(double[] world, double minX, double minY, double maxX, double maxY, RoadClass roadClass, String name, boolean oneWay) {}
    private record Shape(double[] world, String kind, String name) {}

    private final City city;
    private final RoadGraph g;
    private final double[] wx, wy;            // junctions in world units, 0 to 1
    private final List<List<Street>> streets = new ArrayList<>();   // by zoom - MIN_ZOOM
    private final List<Shape> areas = new ArrayList<>();
    private final double minX, minY, maxX, maxY;

    public TileBuilder(City city) {
        this.city = city;
        this.g = city.graph();
        wx = new double[g.nodes];
        wy = new double[g.nodes];
        double x0 = 1, y0 = 1, x1 = 0, y1 = 0;
        for (int v = 0; v < g.nodes; v++) {
            wx[v] = worldX(g.projection.lon(g.x[v]));
            wy[v] = worldY(g.projection.lat(g.y[v]));
            x0 = Math.min(x0, wx[v]); x1 = Math.max(x1, wx[v]);
            y0 = Math.min(y0, wy[v]); y1 = Math.max(y1, wy[v]);
        }
        minX = x0; minY = y0; maxX = x1; maxY = y1;
        List<Street> whole = joinStreets();
        for (int z = MIN_ZOOM; z <= MAX_ZOOM; z++) {
            List<Street> l = new ArrayList<>();
            double halfPixel = 0.5 / (256.0 * (1 << z));
            for (Street s : whole) if (s.roadClass.minZoom <= z) l.add(new Street(Shapes.simplify(s.world, halfPixel), s.minX, s.minY, s.maxX, s.maxY, s.roadClass, s.name, s.oneWay));
            streets.add(l);
        }
        Projection p = g.projection;
        for (City.Area a : city.areas()) {
            double[] w = new double[a.outline().length];
            for (int i = 0; i < w.length; i += 2) { w[i] = worldX(p.lon(a.outline()[i])); w[i + 1] = worldY(p.lat(a.outline()[i + 1])); }
            areas.add(new Shape(w, a.kind(), a.name()));
        }
    }

    public static double worldX(double lon) { return (lon + 180) / 360; }

    public static double worldY(double lat) {
        double s = Math.sin(Math.toRadians(lat));
        return 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI);
    }

    /** The tiles of a zoom level that hold any part of the city: first and last column, first and last row. */
    public int[] range(int z) {
        double n = 1 << z;
        return new int[] {(int) (minX * n), (int) (maxX * n), (int) (minY * n), (int) (maxY * n)};
    }

    public boolean covers(int z, int x, int y) {
        if (z < MIN_ZOOM || z > MAX_ZOOM) return false;
        int[] r = range(z);
        return x >= r[0] && x <= r[1] && y >= r[2] && y <= r[3];
    }

    /** Joins pieces of the same street end to end: one long line needs one start point and one name, and it can be simplified. */
    private List<Street> joinStreets() {
        List<Street> l = new ArrayList<>();
        boolean[] used = new boolean[g.edges];
        for (int e = 0; e < g.edges; e++) {
            if (used[e]) continue;
            java.util.ArrayDeque<Integer> line = new java.util.ArrayDeque<>();
            use(used, e);
            line.add(g.from[e]);
            line.add(g.to[e]);
            boolean oneWay = g.twin[e] < 0;
            for (int v = g.to[e], k; (k = continuation(v, e, used, true, oneWay)) >= 0; v = g.to[k]) { use(used, k); line.addLast(g.to[k]); }
            for (int v = g.from[e], k; (k = continuation(v, e, used, false, oneWay)) >= 0; v = g.from[k]) { use(used, k); line.addFirst(g.from[k]); }
            double[] w = new double[line.size() * 2];
            double x0 = 1, y0 = 1, x1 = 0, y1 = 0;
            int i = 0;
            for (int v : line) {
                w[i++] = wx[v];
                w[i++] = wy[v];
                x0 = Math.min(x0, wx[v]); x1 = Math.max(x1, wx[v]); y0 = Math.min(y0, wy[v]); y1 = Math.max(y1, wy[v]);
            }
            l.add(new Street(w, x0, y0, x1, y1, g.classOf(e), g.nameOf(e), oneWay));
        }
        return l;
    }

    private void use(boolean[] used, int e) {
        used[e] = true;
        if (g.twin[e] >= 0) used[g.twin[e]] = true;
    }

    private int continuation(int v, int like, boolean[] used, boolean onward, boolean oneWay) {
        int lo = onward ? g.head[v] : g.inHead[v], hi = onward ? g.head[v + 1] : g.inHead[v + 1];
        for (int k = lo; k < hi; k++) {
            int e = onward ? k : g.inEdge[k];
            if (!used[e] && g.name[e] == g.name[like] && g.roadClass[e] == g.roadClass[like] && g.twin[e] < 0 == oneWay) return e;
        }
        return -1;
    }

    public byte[] base(int z, int x, int y) {
        Mvt tile = new Mvt();
        double n = 1 << z, margin = BUFFER / (double) Mvt.EXTENT;
        double left = (x - margin) / n, right = (x + 1 + margin) / n, top = (y - margin) / n, bottom = (y + 1 + margin) / n;

        Mvt.Layer area = tile.layer("areas");
        for (Shape a : areas) {
            int[] ring = Shapes.clipRing(local(Shapes.simplify(a.world, 0.5 / (256 * n)), z, x, y), -BUFFER, Mvt.EXTENT + BUFFER);
            if (ring != null) area.feature(Mvt.POLYGON, List.of(ring), "kind", a.kind, "name", a.name);
        }
        area.end();

        Mvt.Layer roads = tile.layer("roads");
        List<Street> list = streets.get(z - MIN_ZOOM);
        for (int c = RoadClass.values().length - 1; c >= 0; c--)                 // small streets come before large ones, so large ones are drawn over them
            for (Street s : list) {
                if (s.roadClass.ordinal() != c || s.maxX < left || s.minX > right || s.maxY < top || s.minY > bottom) continue;
                List<int[]> parts = Shapes.clipLine(local(s.world, z, x, y), -BUFFER, Mvt.EXTENT + BUFFER);
                if (parts.isEmpty()) continue;
                if (z >= 13 || c <= 1) roads.feature(Mvt.LINE, parts, "class", (long) c, "name", s.name, "oneway", s.oneWay ? 1L : 0L);
                else roads.feature(Mvt.LINE, parts, "class", (long) c);
            }
        roads.end();

        Mvt.Layer places = tile.layer("places");
        for (City.Place p : city.places()) {
            if (z < (p.kind().equals("district") ? 11 : 12)) continue;
            double[] q = local(new double[] {wx[p.node()], wy[p.node()]}, z, x, y);
            // A label belongs to one tile only, otherwise it is drawn twice.
            if (q[0] >= 0 && q[0] < Mvt.EXTENT && q[1] >= 0 && q[1] < Mvt.EXTENT)
                places.feature(Mvt.POINT, List.of(new int[] {(int) q[0], (int) q[1]}), "name", p.name(), "kind", p.kind());
        }
        places.end();
        return tile.bytes();
    }

    /** The traffic layer: only measured roads, each drawn in its driving direction, with a level from 0 (free) to 3 (jam). */
    public byte[] traffic(int z, int x, int y, LiveSpeeds live, long nowMillis) {
        Mvt tile = new Mvt();
        Mvt.Layer layer = tile.layer("traffic");
        double n = 1 << z, left = x / n, right = (x + 1) / n, top = y / n, bottom = (y + 1) / n;
        for (int e = 0; e < g.edges; e++) {
            int a = g.from[e], b = g.to[e];
            if (Math.max(wx[a], wx[b]) < left || Math.min(wx[a], wx[b]) > right || Math.max(wy[a], wy[b]) < top || Math.min(wy[a], wy[b]) > bottom) continue;
            if (g.classOf(e).minZoom > z || live.trust(e, nowMillis) <= 0) continue;
            List<int[]> parts = Shapes.clipLine(local(new double[] {wx[a], wy[a], wx[b], wy[b]}, z, x, y), 0, Mvt.EXTENT);
            if (!parts.isEmpty()) layer.feature(Mvt.LINE, parts, "level", (long) level(live.kmh(e), g.classOf(e).freeKmh), "class", (long) g.roadClass[e]);
        }
        layer.end();
        return tile.bytes();
    }

    public static int level(int kmh, int freeKmh) {
        double share = kmh / (double) freeKmh;
        return share < 0.25 ? 3 : share < 0.45 ? 2 : share < 0.70 ? 1 : 0;
    }

    private static double[] local(double[] world, int z, int x, int y) {
        double scale = (double) (1 << z) * Mvt.EXTENT;
        double[] r = new double[world.length];
        for (int i = 0; i < r.length; i += 2) { r[i] = world[i] * scale - (double) x * Mvt.EXTENT; r[i + 1] = world[i + 1] * scale - (double) y * Mvt.EXTENT; }
        return r;
    }
}
