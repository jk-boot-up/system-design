package com.jkbootup.maps.bench;

import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.CityGenerator;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.route.*;
import com.jkbootup.maps.core.tile.TileBuilder;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Measures every routing method on the same trips, for three city sizes, on one thread. Also the cost of new traffic and of tiles. */
public final class RoutingBench {
    static void main(String[] args) {
        int[] sizes = args.length > 0 ? Arrays.stream(args).mapToInt(Integer::parseInt).toArray() : new int[] {100, 200, 400};
        for (int size : sizes) city(size);
    }

    private static void city(int size) {
        long t0 = System.nanoTime();
        City city = CityGenerator.generate(size, CityGenerator.DEFAULT_SEED);
        RoadGraph g = city.graph();
        System.out.printf("%n== %s: %,d junctions, %,d roads, %d bridges, made in %d ms%n", city.edition(), g.nodes, g.edges, city.bridges().size(), since(t0));
        int[] w = g.freeFlowWeights();
        t0 = System.nanoTime();
        CustomizableHierarchy cch = CustomizableHierarchy.build(g);
        long cchBuild = since(t0);
        double[] customize = new double[25];
        CustomizableHierarchy.Metric metric = null;
        for (int i = 0; i < customize.length; i++) { t0 = System.nanoTime(); metric = cch.customize(w); customize[i] = (System.nanoTime() - t0) / 1e6; }
        Arrays.sort(customize, 10, customize.length);
        t0 = System.nanoTime();
        ContractionHierarchy ch = ContractionHierarchy.build(g, w);
        long chBuild = since(t0);
        System.out.printf("customizable: map part %d ms, %,d arcs, first cut %d junctions, longest climb %d; new weights %.1f ms (median)%n", cchBuild, cch.arcs(), cch.dissection.topSeparator, cch.height(), customize[17]);
        System.out.printf("classic: build %d ms, %,d shortcuts%n", chBuild, ch.shortcuts());

        List<Router> routers = List.of(Dijkstra.plain(g, w), new BidirectionalDijkstra(g, w), Dijkstra.aStar(g, w), metric.query(), ch.router());
        System.out.printf("%-14s %12s %12s %12s %12s%n", "method", "junctions", "mean us", "p50 us", "p99 us");
        for (Router r : routers) {
            int trips = r.name().contains("ch") && !r.name().equals("dijkstra") ? 20_000 : 1_000;
            run(r, g, Math.min(trips, 5_000), 1);                 // let the compiler see it first
            double[] us = new double[trips];
            long settled = run(r, g, trips, 2, us);
            Arrays.sort(us);
            System.out.printf("%-14s %,12d %,12.1f %,12.1f %,12.1f%n", r.name(), settled / trips, Arrays.stream(us).average().orElse(0), us[trips / 2], us[trips * 99 / 100]);
        }
        tiles(city);
    }

    private static void run(Router r, RoadGraph g, int trips, long seed) { run(r, g, trips, seed, new double[trips]); }

    private static long run(Router r, RoadGraph g, int trips, long seed, double[] us) {
        Random random = new Random(seed);
        long settled = 0;
        for (int i = 0; i < trips; i++) {
            int s = random.nextInt(g.nodes), t = random.nextInt(g.nodes);
            long t0 = System.nanoTime();
            settled += r.route(s, t, false).settled();
            us[i] = (System.nanoTime() - t0) / 1e3;
        }
        return settled;
    }

    private static void tiles(City city) {
        TileBuilder b = new TileBuilder(city);
        for (int z = TileBuilder.MIN_ZOOM; z <= TileBuilder.MAX_ZOOM; z++) {
            int[] r = b.range(z);
            long t0 = System.nanoTime(), bytes = 0, most = 0;
            int n = 0;
            for (int x = r[0]; x <= r[1]; x++) for (int y = r[2]; y <= r[3]; y++) { int l = b.base(z, x, y).length; bytes += l; most = Math.max(most, l); n++; }
            System.out.printf("tiles z%d: %,5d tiles, %,8d KB, largest %,4d KB, %.2f ms each%n", z, n, bytes / 1024, most / 1024, (System.nanoTime() - t0) / 1e6 / n);
        }
    }

    private static long since(long t0) { return (System.nanoTime() - t0) / 1_000_000; }
}
