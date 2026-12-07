CREATE TABLE events (
    id               uuid PRIMARY KEY,
    name             text        NOT NULL,
    hold_seconds     int         NOT NULL,
    waiting_room     boolean     NOT NULL DEFAULT false,
    admit_per_second int         NOT NULL DEFAULT 50,
    created_by       text        NOT NULL,
    created_at       timestamptz NOT NULL
);

-- One row per seat. The row IS the lock: every change of owner is a conditional update of this row.
CREATE TABLE seats (
    event_id        uuid        NOT NULL REFERENCES events (id) ON DELETE CASCADE,
    seat_id         text        NOT NULL,
    price_cents     bigint      NOT NULL,
    status          text        NOT NULL CHECK (status IN ('AVAILABLE','HELD','SOLD')),
    hold_id         uuid,
    hold_expires_at timestamptz,
    booking_id      uuid,
    PRIMARY KEY (event_id, seat_id),
    CHECK ((status = 'AVAILABLE' AND hold_id IS NULL AND booking_id IS NULL) OR (status = 'HELD' AND hold_id IS NOT NULL AND hold_expires_at IS NOT NULL) OR (status = 'SOLD' AND booking_id IS NOT NULL))
);
CREATE INDEX seats_hold ON seats (hold_id) WHERE hold_id IS NOT NULL;
CREATE INDEX seats_expiring ON seats (hold_expires_at) WHERE status = 'HELD';

CREATE TABLE holds (
    id          uuid PRIMARY KEY,
    event_id    uuid        NOT NULL REFERENCES events (id) ON DELETE CASCADE,
    user_id     text        NOT NULL,
    status      text        NOT NULL CHECK (status IN ('ACTIVE','PAYING','CONFIRMED','EXPIRED','RELEASED')),
    seats       text[]      NOT NULL,
    total_cents bigint      NOT NULL,
    expires_at  timestamptz NOT NULL,
    created_at  timestamptz NOT NULL
);
-- A buyer has at most one live hold per event (stops hoarding).
CREATE UNIQUE INDEX holds_one_live ON holds (event_id, user_id) WHERE status IN ('ACTIVE','PAYING');
CREATE INDEX holds_expiring ON holds (expires_at) WHERE status IN ('ACTIVE','PAYING');

CREATE TABLE bookings (
    id          uuid PRIMARY KEY,
    hold_id     uuid        NOT NULL UNIQUE REFERENCES holds (id),   -- one booking per hold: confirm is idempotent
    event_id    uuid        NOT NULL REFERENCES events (id),
    user_id     text        NOT NULL,
    seats       text[]      NOT NULL,
    total_cents bigint      NOT NULL,
    payment_ref text        NOT NULL,
    created_at  timestamptz NOT NULL
);
CREATE INDEX bookings_user ON bookings (user_id, created_at DESC);
