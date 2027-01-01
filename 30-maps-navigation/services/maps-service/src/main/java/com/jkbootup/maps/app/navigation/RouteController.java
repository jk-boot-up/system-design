package com.jkbootup.maps.app.navigation;

import com.jkbootup.maps.app.shared.ApiException;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@ConditionalOnProperty(name = "maps.role", havingValue = "navigation", matchIfMissing = true)
class RouteController {
    private final Planner planner;

    RouteController(Planner planner) { this.planner = planner; }

    /** Not cacheable: two people rarely ask for the same trip, and the traffic changes every few seconds. */
    @GetMapping("/api/v1/routes")
    ResponseEntity<Planner.Plan> route(@RequestParam String from, @RequestParam String to, @RequestParam(required = false) Instant departAt,
                                       @RequestParam(defaultValue = "0") @Min(0) @Max(3) int alternatives, @RequestParam(defaultValue = "false") boolean roads) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(planner.plan(point(from, "from"), point(to, "to"), departAt, alternatives, roads));
    }

    static Planner.LatLon point(String s, String name) {
        String[] p = s.split(",");
        try {
            double lat = Double.parseDouble(p[0].trim()), lon = Double.parseDouble(p[1].trim());
            if (p.length == 2 && Math.abs(lat) <= 90 && Math.abs(lon) <= 180) return new Planner.LatLon(lat, lon);
        } catch (RuntimeException e) { /* answered below */ }
        throw new ApiException(HttpStatus.BAD_REQUEST, "bad-point", "'" + name + "' must be latitude,longitude, for example 12.01,-38.02.");
    }
}
