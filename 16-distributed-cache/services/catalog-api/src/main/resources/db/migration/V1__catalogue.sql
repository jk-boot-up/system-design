-- The truth. The cache only ever holds copies of these rows, and losing all of the cache loses nothing.
CREATE TABLE products (
    id          bigint PRIMARY KEY,
    name        text        NOT NULL CHECK (length(name) BETWEEN 1 AND 200),
    description text        NOT NULL,
    price_cents bigint      NOT NULL CHECK (price_cents >= 0),
    version     bigint      NOT NULL DEFAULT 1,
    updated_at  timestamptz NOT NULL DEFAULT now()
);

-- Keys that still have to be deleted from the cache. Written in the same transaction as the change of the product, so there is no moment
-- at which the product has changed and nobody knows that the cache must follow.
CREATE TABLE cache_invalidations (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    cache_key  text        NOT NULL,
    not_before timestamptz NOT NULL,
    attempts   integer     NOT NULL DEFAULT 0
);

CREATE INDEX cache_invalidations_due ON cache_invalidations (not_before);
