package com.jkbootup.maps.app.traffic;

import com.jkbootup.maps.app.shared.ApiException;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.app.shared.OperatorGate;
import com.jkbootup.maps.app.shared.Store;
import com.jkbootup.maps.core.city.City;
import com.jkbootup.maps.core.city.RoadGraph;
import com.jkbootup.maps.core.match.SegmentGrid;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Closed roads, and what became of predicted arrivals. */
@RestController
@ConditionalOnProperty(name = "maps.role", havingValue = "traffic")
class OperationsController {
    /** Either a bridge by name, or the road nearest to a point. */
    record Close(@Size(max = 80) String bridge, @DecimalMin("-90") @DecimalMax("90") Double lat, @DecimalMin("-180") @DecimalMax("180") Double lon, @NotBlank @Size(max = 200) String reason) {}
    record Arrival(@Positive @Max(1_000_000) int metres, @Positive @Max(86_400) int predictedSeconds, @Positive @Max(86_400) int actualSeconds) {}

    private final Store store;
    private final MapWorld world;
    private final OperatorGate gate;

    OperationsController(Store store, MapWorld world, OperatorGate gate) {
        this.store = store;
        this.world = world;
        this.gate = gate;
    }

    @PutMapping("/api/v1/closures/{id}")
    ResponseEntity<Store.Closure> close(@RequestHeader(value = "Authorization", required = false) String who, @PathVariable @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String id, @Valid @RequestBody Close c) {
        gate.check(who);
        List<Integer> roads = roads(c);
        boolean fresh = store.addClosure(id, world.city().edition(), roads, c.reason);
        Store.Closure stored = store.closure(id).orElseThrow();
        if (!fresh && (!stored.roads().equals(roads) || !stored.reason().equals(c.reason) || stored.removedAt() != null))
            throw new ApiException(HttpStatus.CONFLICT, "closure-exists", "This id already names another closure, or one that has ended.");
        return ResponseEntity.status(fresh ? HttpStatus.CREATED : HttpStatus.OK).body(stored);
    }

    private List<Integer> roads(Close c) {
        RoadGraph g = world.graph();
        List<Integer> roads = new ArrayList<>();
        if (c.bridge != null) {
            City.Bridge b = world.city().bridge(c.bridge);
            if (b == null) throw new ApiException(HttpStatus.NOT_FOUND, "no-such-bridge", "The city has no bridge of this name.");
            roads.add(b.eastward());
            roads.add(b.westward());
        } else if (c.lat != null && c.lon != null) {
            SegmentGrid.Spot s = world.grid().nearest(g.projection.x(c.lon), g.projection.y(c.lat), 300);
            if (s == null) throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "no-road-near", "No road within 300 metres of this point.");
            roads.add(s.edge());
            if (g.twin[s.edge()] >= 0) roads.add(g.twin[s.edge()]);
        } else throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "which-road", "Name a bridge or give lat and lon.");
        return roads;
    }

    @DeleteMapping("/api/v1/closures/{id}")
    ResponseEntity<Void> open(@RequestHeader(value = "Authorization", required = false) String who, @PathVariable String id) {
        gate.check(who);
        if (!store.removeClosure(id)) throw new ApiException(HttpStatus.NOT_FOUND, "no-such-closure", "No closure has this id.");
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/v1/closures")
    List<Store.Closure> closures() { return store.activeClosures(world.city().edition()); }

    @PutMapping("/api/v1/trips/{id}/arrival")
    ResponseEntity<Void> arrived(@PathVariable UUID id, @Valid @RequestBody Arrival a) {
        store.saveTrip(id, a.metres, a.predictedSeconds, a.actualSeconds);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/v1/trips/accuracy")
    Store.Accuracy accuracy() { return store.accuracyOfLastHour(); }
}
