CREATE EXTENSION IF NOT EXISTS btree_gist;   -- lets one exclusion constraint combine "same room" (=) with "overlapping stay" (&&)

CREATE TABLE hotels (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name          text NOT NULL UNIQUE,
    city          text NOT NULL,
    zone          text NOT NULL,              -- IANA name, never an offset: offsets change twice a year
    currency      char(3) NOT NULL,
    check_in_time time NOT NULL DEFAULT '15:00'
);
CREATE INDEX hotels_city ON hotels (city);

CREATE TABLE room_types (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    hotel_id         bigint NOT NULL REFERENCES hotels (id),
    name             text   NOT NULL,
    sleeps           int    NOT NULL CHECK (sleeps BETWEEN 1 AND 12),
    rooms            int    NOT NULL CHECK (rooms > 0),
    overbook_pct     int    NOT NULL CHECK (overbook_pct BETWEEN 0 AND 30),
    base_price_cents bigint NOT NULL CHECK (base_price_cents > 0),
    weekend_pct      int    NOT NULL DEFAULT 0,
    UNIQUE (hotel_id, name)
);

CREATE TABLE rooms (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    room_type_id bigint NOT NULL REFERENCES room_types (id),
    number       text   NOT NULL,
    UNIQUE (room_type_id, number)
);

-- The heart of the system: one row per room type and night. A stay of three nights touches three rows, in date order.
-- fillfactor leaves space in each page, so an update of the counters stays on its page and touches no index (a heap-only update).
CREATE TABLE room_nights (
    room_type_id bigint NOT NULL REFERENCES room_types (id),
    night        date   NOT NULL,             -- a calendar date of the hotel, not an instant
    total        int    NOT NULL CHECK (total >= 0),
    sell_limit   int    NOT NULL CHECK (sell_limit >= 0),
    held         int    NOT NULL DEFAULT 0 CHECK (held >= 0),
    sold         int    NOT NULL DEFAULT 0 CHECK (sold >= 0),
    price_cents  bigint NOT NULL CHECK (price_cents > 0),
    version      bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (room_type_id, night),
    CONSTRAINT never_above_the_limit CHECK (held + sold <= sell_limit)
) WITH (fillfactor = 70);

CREATE TABLE reservations (
    id                uuid PRIMARY KEY,
    hotel_id          bigint NOT NULL REFERENCES hotels (id),
    room_type_id      bigint NOT NULL REFERENCES room_types (id),
    guest             text   NOT NULL,
    check_in          date   NOT NULL,
    check_out         date   NOT NULL,
    rooms             int    NOT NULL CHECK (rooms BETWEEN 1 AND 5),
    guests            int    NOT NULL CHECK (guests > 0),
    plan              text   NOT NULL,
    status            text   NOT NULL CHECK (status IN ('HELD','PAYING','CONFIRMED','CHECKED_IN','CHECKED_OUT','EXPIRED','RELEASED','CANCELLED','NO_SHOW','WALKED')),
    currency          char(3) NOT NULL,
    total_cents       bigint NOT NULL,        -- the price and the promise are copied at booking time; later price changes do not touch them
    first_night_cents bigint NOT NULL,
    cancel_by         timestamptz,            -- null: this plan has no free cancellation
    expires_at        timestamptz NOT NULL,   -- when a hold ends, or when a payment is looked into
    attempt           int    NOT NULL DEFAULT 0,
    payment_key       text,
    payment_ref       text,
    refund_cents      bigint NOT NULL DEFAULT 0,
    refund_state      text   NOT NULL DEFAULT 'NONE' CHECK (refund_state IN ('NONE','PENDING','DONE')),
    created_at        timestamptz NOT NULL,
    updated_at        timestamptz NOT NULL,
    CHECK (check_out > check_in)
);
-- Partial indexes: the jobs look for a handful of rows among millions, and only those rows are in the index.
CREATE INDEX reservations_waiting ON reservations (expires_at) WHERE status IN ('HELD','PAYING');
CREATE INDEX reservations_live_by_guest ON reservations (guest) WHERE status IN ('HELD','PAYING');
CREATE INDEX reservations_refunds ON reservations (updated_at) WHERE refund_state = 'PENDING';
CREATE INDEX reservations_arrivals ON reservations (check_in) WHERE status = 'CONFIRMED';
CREATE INDEX reservations_by_guest ON reservations (guest, created_at DESC);
CREATE INDEX reservations_by_type ON reservations (room_type_id, check_in) WHERE status IN ('HELD','PAYING','CONFIRMED','CHECKED_IN');

-- Which room, decided at check-in. Two stays in one room can never overlap; [) makes leaving and arriving on the same day fine.
CREATE TABLE room_assignments (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reservation_id uuid   NOT NULL REFERENCES reservations (id),
    room_id        bigint NOT NULL REFERENCES rooms (id),
    stay           daterange NOT NULL,
    CONSTRAINT one_guest_per_room EXCLUDE USING gist (room_id WITH =, stay WITH &&)
);
CREATE INDEX room_assignments_reservation ON room_assignments (reservation_id);

CREATE TABLE idempotency_keys (
    guest          text NOT NULL,
    key            text NOT NULL,
    request_hash   text NOT NULL,
    reservation_id uuid NOT NULL,
    created_at     timestamptz NOT NULL,
    PRIMARY KEY (guest, key)
);

CREATE TABLE outbox (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id     uuid NOT NULL UNIQUE,
    type         text NOT NULL,
    reservation  uuid NOT NULL,
    payload      text NOT NULL,
    created_at   timestamptz NOT NULL,
    published_at timestamptz
);
CREATE INDEX outbox_waiting ON outbox (id) WHERE published_at IS NULL;

CREATE TABLE guest_messages (
    event_id   uuid PRIMARY KEY,              -- the event's id: the same event twice is one message
    guest      text NOT NULL,
    subject    text NOT NULL,
    created_at timestamptz NOT NULL
);

-- The race laboratory works on copies, so that a deliberately broken strategy can never touch real nights.
CREATE TABLE lab_nights (LIKE room_nights INCLUDING ALL);
CREATE TABLE lab_claims (run bigint NOT NULL, racer int NOT NULL);
