package com.jkbootup.ride.api;

import com.jkbootup.ride.RideProperties;
import com.jkbootup.ride.core.Pricing;
import com.jkbootup.ride.core.TokenService;
import com.jkbootup.ride.geo.GeoMath;
import com.jkbootup.ride.service.DispatchService;
import com.jkbootup.ride.service.DispatchService.ApiException;
import com.jkbootup.ride.store.TripStore.Trip;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class RideController {
    record TokenRequest(String userId) {}
    record Point(Double lat, Double lon) {}
    record RideRequest(Point pickup, Point dropoff) {}
    record LocationUpdate(Double lat, Double lon, Boolean available) {}
    record TripView(String id, String status, String riderId, String driverId, Point pickup, Point dropoff, double surge, long estimateCents, Long finalCents,
                    Integer offerSecondsLeft, Integer pickupEtaSeconds, String cancelReason, Instant createdAt) {}

    private final TokenService tokens;
    private final DispatchService dispatch;
    private final RideProperties props;
    private final Clock clock;

    RideController(TokenService tokens, DispatchService dispatch, RideProperties props, Clock clock) {
        this.tokens = tokens;
        this.dispatch = dispatch;
        this.props = props;
        this.clock = clock;
    }

    private String user(HttpServletRequest req) {
        String h = req.getHeader("Authorization");
        return tokens.verify(h != null && h.startsWith("Bearer ") ? h.substring(7).strip() : null).orElseThrow(() -> new ApiException(401, "UNAUTHENTICATED", "a valid bearer token is required"));
    }

    private static double need(Double v, String what) {
        if (v == null) throw new ApiException(400, "INVALID_COORDINATES", what + " is required");
        return v;
    }

    private TripView view(Trip t) {
        Integer left = t.offerExpiresAt() == null ? null : (int) Math.max(0, Duration.between(clock.instant(), t.offerExpiresAt()).toSeconds());
        return new TripView(t.id(), t.status(), t.riderId(), t.driverId(), new Point(t.pickupLat(), t.pickupLon()), new Point(t.dropoffLat(), t.dropoffLon()), t.surge(),
                t.estimateCents(), t.finalCents(), left, null, t.cancelReason(), t.createdAt());
    }

    @PostMapping("/dev/token")
    Map<String, String> devToken(@RequestBody TokenRequest r) {
        if (!props.devTokens()) throw new ApiException(404, "NOT_FOUND", "not found");
        if (r.userId() == null || !TokenService.USER.matcher(r.userId()).matches()) throw new ApiException(400, "INVALID_USER", "userId is 1-64 characters of A-Z a-z 0-9 . _ @ -");
        return Map.of("token", tokens.issue(r.userId()));
    }

    // ---- driver
    @PutMapping("/drivers/me/location")
    ResponseEntity<Void> location(HttpServletRequest req, @RequestBody LocationUpdate u) {
        dispatch.updateLocation(user(req), need(u.lat(), "lat"), need(u.lon(), "lon"), u.available() == null || u.available());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/drivers/me/location")
    ResponseEntity<Void> offline(HttpServletRequest req) {
        dispatch.goOffline(user(req));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/drivers/me/offer")
    ResponseEntity<TripView> offer(HttpServletRequest req) {
        return dispatch.currentOffer(user(req)).map(t -> ResponseEntity.ok(view(t))).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/trips/{id}/accept")
    TripView accept(HttpServletRequest req, @PathVariable String id) { return view(dispatch.accept(user(req), id)); }

    @PostMapping("/trips/{id}/decline")
    TripView decline(HttpServletRequest req, @PathVariable String id) { return view(dispatch.decline(user(req), id)); }

    @PostMapping("/trips/{id}/start")
    TripView start(HttpServletRequest req, @PathVariable String id) { return view(dispatch.start(user(req), id)); }

    @PostMapping("/trips/{id}/complete")
    TripView complete(HttpServletRequest req, @PathVariable String id) { return view(dispatch.complete(user(req), id)); }

    // ---- rider
    @PostMapping("/rides")
    ResponseEntity<TripView> request(HttpServletRequest req, @RequestBody RideRequest r) {
        if (r.pickup() == null || r.dropoff() == null) throw new ApiException(400, "INVALID_COORDINATES", "pickup and dropoff are required");
        Trip t = dispatch.request(user(req), need(r.pickup().lat(), "pickup.lat"), need(r.pickup().lon(), "pickup.lon"), need(r.dropoff().lat(), "dropoff.lat"), need(r.dropoff().lon(), "dropoff.lon"));
        return ResponseEntity.status(HttpStatus.ACCEPTED).location(URI.create("/api/v1/trips/" + t.id())).body(view(t));
    }

    @GetMapping("/trips/{id}")
    TripView get(HttpServletRequest req, @PathVariable String id) { return view(dispatch.view(user(req), id)); }

    @PostMapping("/trips/{id}/cancel")
    TripView cancel(HttpServletRequest req, @PathVariable String id) { return view(dispatch.cancel(user(req), id)); }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException e) { return problem(e.status, e.code, e.getMessage()); }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable(Exception e) { return problem(400, "INVALID_REQUEST", "the request body is missing or not valid JSON for this endpoint"); }

    private static ResponseEntity<ProblemDetail> problem(int status, String code, String detail) {
        ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.valueOf(status), detail);
        p.setTitle(code);
        p.setProperty("code", code);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(p);
    }
}
