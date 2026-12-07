-- Trips and the offers made for them. The two partial unique indexes ARE the concurrency control: the database refuses to put a
-- driver on two active trips, or a rider in two, however many dispatchers race.

CREATE TABLE trips (
    id               uuid PRIMARY KEY,
    rider_id         text NOT NULL,
    driver_id        text,
    status           text NOT NULL CHECK (status IN ('SEARCHING','OFFERED','ACCEPTED','IN_PROGRESS','COMPLETED','CANCELLED','NO_DRIVERS')),
    pickup_lat       double precision NOT NULL,
    pickup_lon       double precision NOT NULL,
    pickup_cell      text NOT NULL,                       -- geohash, precision 5: the "area" for surge pricing
    dropoff_lat      double precision NOT NULL,
    dropoff_lon      double precision NOT NULL,
    surge            numeric(3,1) NOT NULL,
    estimate_cents   bigint NOT NULL,
    final_cents      bigint,
    offer_expires_at timestamptz,
    cancel_reason    text,
    created_at       timestamptz NOT NULL,
    updated_at       timestamptz NOT NULL
);
CREATE UNIQUE INDEX one_active_trip_per_driver ON trips (driver_id) WHERE driver_id IS NOT NULL AND status IN ('OFFERED','ACCEPTED','IN_PROGRESS');
CREATE UNIQUE INDEX one_active_trip_per_rider ON trips (rider_id) WHERE status IN ('SEARCHING','OFFERED','ACCEPTED','IN_PROGRESS');
CREATE INDEX trips_open_by_cell ON trips (pickup_cell, created_at) WHERE status IN ('SEARCHING','OFFERED');
CREATE INDEX trips_offer_expiry ON trips (offer_expires_at) WHERE status = 'OFFERED';

CREATE TABLE trip_offers (
    trip_id     uuid NOT NULL REFERENCES trips (id),
    driver_id   text NOT NULL,
    offered_at  timestamptz NOT NULL,
    outcome     text,                                     -- DECLINED, EXPIRED, ACCEPTED, CANCELLED
    PRIMARY KEY (trip_id, driver_id)
);
