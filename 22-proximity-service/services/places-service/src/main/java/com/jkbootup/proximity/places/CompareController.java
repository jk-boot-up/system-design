package com.jkbootup.proximity.places;

import com.jkbootup.proximity.geo.Answer;
import com.jkbootup.proximity.geo.CellIndex;
import com.jkbootup.proximity.geo.GeohashIndex;
import com.jkbootup.proximity.geo.LatLng;
import com.jkbootup.proximity.geo.QuadtreeIndex;
import com.jkbootup.proximity.geo.Query;
import com.jkbootup.proximity.geo.SpatialIndex;
import com.jkbootup.proximity.world.World;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** For learning only, off by default: one question to all indexes and to PostGIS, with the cells that each of them opened. */
@RestController
@RequestMapping("/api/v1/compare")
@ConditionalOnProperty("places.compare")
class CompareController {
    record Way(String index, int matched, int cells, int checked, double micros, List<Long> nearest, List<List<LatLng>> rings) {}
    record Spot(double lat, double lng, String category) {}
    record Comparison(boolean allAgree, List<Way> ways, List<Spot> places) {}

    /** The picture also shows what the cells hold outside the circle, up to this distance in metres. */
    private static final double PICTURE_LIMIT = 150_000;

    private final PlaceStore store;
    private final PlacesProperties props;
    private final List<SpatialIndex> indexes = new ArrayList<>();

    CompareController(PlaceStore store, PlacesProperties props) {
        this.store = store;
        this.props = props;
    }

    /** Built at the first question. The three copies cost memory, which is why this is not part of the serving path. */
    private synchronized List<SpatialIndex> indexes() {
        if (indexes.isEmpty()) {
            List<SpatialIndex> fresh = List.of(new CellIndex(), new GeohashIndex(), new QuadtreeIndex());
            store.loadAll(p -> fresh.forEach(i -> i.put(p)));
            indexes.addAll(fresh);
        }
        return indexes;
    }

    @GetMapping
    Comparison compare(@RequestParam double lat, @RequestParam double lng, @RequestParam(defaultValue = "1000") double radius, @RequestParam(required = false) String category) {
        Query q = PlacesController.query(lat, lng, radius, category, 20, props);
        List<Way> ways = new ArrayList<>();
        for (SpatialIndex i : indexes()) ways.add(ask(i.name(), q, i::within, i.cells(q)));
        ways.add(ask("postgis", q, store::within, List.of()));
        boolean agree = ways.stream().allMatch(w -> w.matched() == ways.getFirst().matched() && w.nearest().equals(ways.getFirst().nearest()));
        List<Spot> spots = indexes().getFirst().within(new Query(q.centre(), Math.min(radius * 3, PICTURE_LIMIT), 3_000, q.tag())).hits().stream()
            .map(h -> new Spot(h.point().lat(), h.point().lng(), World.CATEGORIES.get(h.point().tag()))).toList();
        return new Comparison(agree, ways, spots);
    }

    private static Way ask(String name, Query q, Function<Query, Answer> how, List<List<LatLng>> rings) {
        long t = System.nanoTime();
        Answer a = how.apply(q);
        double micros = Math.round((System.nanoTime() - t) / 100.0) / 10.0;
        return new Way(name, a.matched(), a.cells(), a.candidates(), micros, a.hits().stream().map(h -> h.point().id()).toList(), rings);
    }
}
