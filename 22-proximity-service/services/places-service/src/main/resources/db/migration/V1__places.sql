CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE places (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    owner           text        NOT NULL,
    name            text        NOT NULL CHECK (length(name) BETWEEN 1 AND 120),
    category        text        NOT NULL CHECK (category IN ('cafe', 'restaurant', 'pharmacy', 'fuel', 'grocery', 'park', 'museum', 'repair')),
    lat             double precision NOT NULL CHECK (lat BETWEEN -90 AND 90),
    lng             double precision NOT NULL CHECK (lng BETWEEN -180 AND 180),
    -- Computed by the database, so it cannot drift away from lat and lng. geography measures in metres on the globe, also over the 180th meridian.
    location        geography(Point, 4326) GENERATED ALWAYS AS (ST_SetSRID(ST_MakePoint(lng, lat), 4326)::geography) STORED,
    version         integer     NOT NULL DEFAULT 1,
    deleted         boolean     NOT NULL DEFAULT false,
    idempotency_key text        UNIQUE,
    -- The transaction that wrote this row last. Nodes ask for "changes since", see ADR 0004: a sequence number would lose changes.
    changed_by_tx   xid8        NOT NULL DEFAULT pg_current_xact_id(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX places_location ON places USING gist (location) WHERE NOT deleted;
CREATE INDEX places_changes ON places (changed_by_tx);

-- Every writer, also a person with a SQL prompt, marks the row as changed. A marker set by application code would be forgotten one day.
CREATE FUNCTION mark_changed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.changed_by_tx := pg_current_xact_id();
    NEW.version := OLD.version + 1;
    NEW.updated_at := now();
    RETURN NEW;
END $$;

CREATE TRIGGER places_mark_changed BEFORE UPDATE ON places FOR EACH ROW EXECUTE FUNCTION mark_changed();

-- A row removed for good would leave no trace for the nodes to read: rows are only marked as deleted.
CREATE FUNCTION refuse_delete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'set deleted = true instead: the nodes learn about changes from the row itself';
END $$;

CREATE TRIGGER places_refuse_delete BEFORE DELETE ON places FOR EACH ROW EXECUTE FUNCTION refuse_delete();
