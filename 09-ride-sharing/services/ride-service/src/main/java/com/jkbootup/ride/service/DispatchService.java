package com.jkbootup.ride.service;

import com.jkbootup.ride.RideProperties;
import com.jkbootup.ride.core.Pricing;
import com.jkbootup.ride.geo.GeoIndex;
import com.jkbootup.ride.geo.GeoMath;
import com.jkbootup.ride.geo.Geohash;
import com.jkbootup.ride.store.TripStore;
import com.jkbootup.ride.store.TripStore.Trip;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Matches riders with drivers. The trip row is the single source of truth and a state machine:
 * SEARCHING -> OFFERED -> ACCEPTED -> IN_PROGRESS -> COMPLETED, with SEARCHING/OFFERED/ACCEPTED -> CANCELLED and SEARCHING -> NO_DRIVERS.
 * One driver gets one offer at a time; a declined or expired offer goes to the next-nearest driver not yet asked.
 * A driver can never hold two active trips and a rider never two: partial unique indexes make the database refuse it.
 */
@Service
public class DispatchService {
    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    public static class ApiException extends RuntimeException {
        public final int status;
        public final String code;
        public ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    }

    private final TripStore trips;
    private final GeoIndex index;
    private final RideProperties props;
    private final Clock clock;
    private final TransactionTemplate tx;

    public DispatchService(TripStore trips, GeoIndex index, RideProperties props, Clock clock, TransactionTemplate tx) {
        this.trips = trips;
        this.index = index;
        this.props = props;
        this.clock = clock;
        this.tx = tx;
    }

    // ---- drivers
    /** A driver's heartbeat. A driver on a trip is never advertised as available, whatever the app says. */
    public void updateLocation(String driverId, double lat, double lon, boolean available) {
        validPoint(lat, lon);
        boolean free = available && !trips.hasActiveTrip(driverId);
        index.update(driverId, lat, lon, free, clock.millis());
    }

    public void goOffline(String driverId) { index.remove(driverId); }

    public Optional<Trip> currentOffer(String driverId) { return trips.currentOffer(driverId); }

    // ---- riders
    public Trip request(String riderId, double plat, double plon, double dlat, double dlon) {
        validPoint(plat, plon);
        validPoint(dlat, dlon);
        double straight = GeoMath.distanceM(plat, plon, dlat, dlon);
        if (straight > props.maxTripKm() * 1000) throw new ApiException(400, "TRIP_TOO_LONG", "trips are limited to " + props.maxTripKm() + " km");
        Instant now = clock.instant();
        String cell = Geohash.encode(plat, plon, 5);
        int demand = trips.openRequestsIn(cell, now.minus(Duration.ofMinutes(5))) + 1;                 // including this request
        int supply = index.countAvailable(plat, plon, props.searchRadiusM(), clock.millis());
        double surge = Pricing.surge(demand, supply);
        String id = UUID.randomUUID().toString();
        if (!trips.insert(id, riderId, plat, plon, cell, dlat, dlon, surge, Pricing.estimateCents(straight, surge), now)) {
            throw new ApiException(409, "ACTIVE_TRIP_EXISTS", "you already have a trip in progress");
        }
        dispatch(id);
        return trips.find(id).orElseThrow();
    }

    /** Offers the trip to the nearest eligible driver, or ends the search when there is none. */
    void dispatch(String tripId) {
        for (int attempt = 0; attempt < 20; attempt++) {
            Trip t = trips.find(tripId).orElseThrow();
            if (!t.status().equals("SEARCHING")) return;
            Set<String> asked = new HashSet<>(trips.offeredDrivers(tripId));
            List<GeoIndex.Hit> candidates = index.nearby(t.pickupLat(), t.pickupLon(), props.searchRadiusM(), props.candidatesPerRound(), clock.millis(), asked);
            if (candidates.isEmpty()) { trips.markNoDrivers(tripId, clock.instant()); return; }
            for (GeoIndex.Hit hit : candidates) {
                Instant now = clock.instant();
                if (trips.offer(tripId, hit.id(), now, now.plus(props.offerTtl()))) {
                    index.update(hit.id(), hit.loc().lat(), hit.loc().lon(), false, clock.millis());      // hide from other searches at once
                    return;
                }
                if (!trips.find(tripId).orElseThrow().status().equals("SEARCHING")) return;               // cancelled meanwhile
            }
        }
        trips.markNoDrivers(tripId, clock.instant());
    }

    public Trip accept(String driverId, String tripId) {
        Trip t = trip(tripId);
        if (!trips.accept(tripId, driverId, clock.instant())) {
            if (t.driverId() != null && t.driverId().equals(driverId) && t.status().equals("OFFERED")) throw new ApiException(409, "OFFER_EXPIRED", "the offer has expired");
            throw new ApiException(409, "NOT_OFFERED", "this trip is not offered to you");
        }
        trips.recordOutcome(tripId, driverId, "ACCEPTED");
        return trip(tripId);
    }

    public Trip decline(String driverId, String tripId) {
        trip(tripId);
        Optional<String> released = trips.releaseOffer(tripId, driverId, "DECLINED", clock.instant());
        if (released.isEmpty()) throw new ApiException(409, "NOT_OFFERED", "this trip is not offered to you");
        trips.recordOutcome(tripId, driverId, "DECLINED");
        dispatch(tripId);
        return trip(tripId);
    }

    public Trip start(String driverId, String tripId) {
        trip(tripId);
        if (!trips.transition(tripId, driverId, "ACCEPTED", "IN_PROGRESS", clock.instant())) throw new ApiException(409, "INVALID_STATE", "the trip is not accepted by you");
        return trip(tripId);
    }

    public Trip complete(String driverId, String tripId) {
        Trip t = trip(tripId);
        if (!trips.complete(tripId, driverId, t.estimateCents(), clock.instant())) throw new ApiException(409, "INVALID_STATE", "the trip is not in progress with you");
        return trip(tripId);
    }

    /** Rider or assigned driver may cancel until the trip starts. */
    public Trip cancel(String userId, String tripId) {
        Trip t = trip(tripId);
        if (!userId.equals(t.riderId()) && !userId.equals(t.driverId())) throw new ApiException(403, "NOT_YOUR_TRIP", "you are not part of this trip");
        if (!trips.cancel(tripId, userId.equals(t.riderId()) ? "RIDER" : "DRIVER", clock.instant())) throw new ApiException(409, "INVALID_STATE", "the trip can no longer be cancelled");
        if (t.driverId() != null) trips.recordOutcome(tripId, t.driverId(), "CANCELLED");
        return trip(tripId);
    }

    public Trip view(String userId, String tripId) {
        Trip t = trip(tripId);
        if (!userId.equals(t.riderId()) && !userId.equals(t.driverId())) throw new ApiException(403, "NOT_YOUR_TRIP", "you are not part of this trip");
        return t;
    }

    private Trip trip(String id) {
        try { UUID.fromString(id); } catch (IllegalArgumentException e) { throw new ApiException(404, "TRIP_NOT_FOUND", "no such trip"); }
        return trips.find(id).orElseThrow(() -> new ApiException(404, "TRIP_NOT_FOUND", "no such trip"));
    }

    // ---- expiry
    @Scheduled(fixedDelayString = "${ride.sweep-interval:1s}")
    void sweepScheduled() {
        if (props.sweeperEnabled()) sweep();
    }

    /** Moves every expired offer on to the next driver. Safe to run on many nodes at once. @return offers expired */
    public int sweep() {
        Instant now = clock.instant();
        List<String> expired = tx.execute(s -> trips.lockExpiredOffers(now, 100).stream().map(t -> {
            trips.releaseOffer(t.id(), null, "EXPIRED", now);
            trips.recordOutcome(t.id(), t.driverId(), "EXPIRED");
            return t.id();
        }).toList());
        if (expired == null) return 0;
        for (String id : expired) {
            try { dispatch(id); } catch (RuntimeException e) { log.warn("re-dispatch of {} failed: {}", id, e.toString()); }
        }
        return expired.size();
    }

    private static void validPoint(double lat, double lon) {
        if (Double.isNaN(lat) || Double.isNaN(lon) || lat < -90 || lat > 90 || lon < -180 || lon > 180) throw new ApiException(400, "INVALID_COORDINATES", "latitude must be -90..90 and longitude -180..180");
    }
}
