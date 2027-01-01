package com.jkbootup.maps.app.fleet;

import com.jkbootup.maps.app.shared.ApiException;
import com.jkbootup.maps.app.shared.MapWorld;
import com.jkbootup.maps.app.shared.OperatorGate;
import com.jkbootup.maps.core.city.City;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.util.List;

/** The hand of fate: slows a bridge down in the simulated world. The navigation is told nothing; it has to find out. */
@RestController
@ConditionalOnProperty(name = "maps.role", havingValue = "fleet")
class FleetController {
    record Jam(@DecimalMin("0.02") @DecimalMax("1") double factor) {}
    record State(int vehicles, long positionsSent, long positionsRefused, long arrivals, long routeFailures, String mainBridge, double mainBridgeTrueKmh, List<String> jams) {}

    private final FleetRunner fleet;
    private final MapWorld world;
    private final OperatorGate gate;
    private final Clock clock;

    FleetController(FleetRunner fleet, MapWorld world, OperatorGate gate, Clock clock) {
        this.fleet = fleet;
        this.world = world;
        this.gate = gate;
        this.clock = clock;
    }

    @GetMapping("/sim")
    State state() {
        return new State(fleet.vehicles, fleet.sent.get(), fleet.refused.get(), fleet.arrivals.get(), fleet.routeFailures.get(), fleet.mainBridge.name(),
                Math.round(fleet.truth.kmh(fleet.mainBridge.eastward(), clock.millis()) * 10) / 10.0, fleet.truth.jams().keySet().stream().map(world.graph()::nameOf).distinct().toList());
    }

    /** A factor of 1 ends the jam. */
    @PutMapping("/sim/jams/{bridge}")
    State jam(@RequestHeader(value = "Authorization", required = false) String who, @PathVariable String bridge, @Valid @RequestBody Jam jam) {
        gate.check(who);
        City.Bridge b = world.city().bridge(bridge);
        if (b == null) throw new ApiException(HttpStatus.NOT_FOUND, "no-such-bridge", "The city has no bridge of this name.");
        fleet.truth.jam(b.eastward(), jam.factor);
        fleet.truth.jam(b.westward(), jam.factor);
        return state();
    }
}
