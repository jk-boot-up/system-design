-- One row per hour of the week. The speeds of all roads of that hour lie in one value, one byte per road in the order of the road ids: a node reads
-- the whole table once at start, and nobody ever asks for a single road. As one row per road and hour it would be 168 times the number of roads.
CREATE TABLE usual_speed (
    edition text     NOT NULL,
    slot    smallint NOT NULL CHECK (slot BETWEEN 0 AND 167),
    kmh     bytea    NOT NULL,
    PRIMARY KEY (edition, slot)
);

-- A closure is named by the operator, so sending it again is harmless. It is never deleted: removed_at ends it.
CREATE TABLE closure (
    id         text        PRIMARY KEY CHECK (length(id) BETWEEN 1 AND 64),
    edition    text        NOT NULL,
    roads      integer[]   NOT NULL CHECK (cardinality(roads) BETWEEN 1 AND 100),
    reason     text        NOT NULL CHECK (length(reason) <= 200),
    created_at timestamptz NOT NULL DEFAULT now(),
    removed_at timestamptz
);
CREATE INDEX closure_active ON closure (edition) WHERE removed_at IS NULL;

-- What was promised and what came true. Deliberately without start, end or vehicle: the error can be studied without knowing who went where.
CREATE TABLE trip_result (
    trip_id           uuid        PRIMARY KEY,
    arrived_at        timestamptz NOT NULL DEFAULT now(),
    metres            integer     NOT NULL CHECK (metres > 0),
    predicted_seconds integer     NOT NULL CHECK (predicted_seconds > 0),
    actual_seconds    integer     NOT NULL CHECK (actual_seconds > 0)
);
CREATE INDEX trip_result_time ON trip_result (arrived_at);
