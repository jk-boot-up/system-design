-- The auction row is the lock and the whole deciding state of an auction. fillfactor leaves room in each page, so that most
-- bids update the row in place (a heap-only update) without touching an index.
CREATE TABLE auction (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    seller         text        NOT NULL,
    title          text        NOT NULL,
    start_price    bigint      NOT NULL CHECK (start_price > 0),
    reserve_price  bigint      CHECK (reserve_price >= start_price),
    starts_at      timestamptz NOT NULL,
    first_ends_at  timestamptz NOT NULL,
    ends_at        timestamptz NOT NULL CHECK (ends_at >= first_ends_at),
    status         text        NOT NULL CHECK (status IN ('OPEN', 'SOLD', 'UNSOLD', 'CANCELLED')),
    price          bigint      NOT NULL,
    leader         text,
    leader_max     bigint      NOT NULL DEFAULT 0,
    bid_count      integer     NOT NULL DEFAULT 0,
    seq            bigint      NOT NULL DEFAULT 0,
    extensions     integer     NOT NULL DEFAULT 0,
    last_event_at  timestamptz NOT NULL,
    create_key     text        NOT NULL,
    UNIQUE (seller, create_key),
    CHECK (first_ends_at > starts_at),
    CHECK (leader IS NULL OR price <= leader_max),
    CHECK (leader IS DISTINCT FROM seller),
    CHECK (status <> 'SOLD' OR leader IS NOT NULL)
) WITH (fillfactor = 70);

-- Only open auctions are in it, so finding what is due stays cheap however many old auctions there are.
CREATE INDEX auction_due ON auction (ends_at) WHERE status = 'OPEN';

-- Accepted bids only. A refused bid stays refused for ever (prices only rise), so there is nothing to remember about it.
CREATE TABLE bid (
    auction_id     bigint      NOT NULL REFERENCES auction (id),
    seq            bigint      NOT NULL,
    bidder         text        NOT NULL,
    max_amount     bigint      NOT NULL,
    outcome        text        NOT NULL,
    price_after    bigint      NOT NULL,
    minimum_after  bigint      NOT NULL,
    ends_at_after  timestamptz NOT NULL,
    placed_at      timestamptz NOT NULL,
    idem_key       text        NOT NULL,
    PRIMARY KEY (auction_id, seq),
    UNIQUE (auction_id, idem_key, bidder)
);

-- Work that must happen after a commit. It is written in the same transaction as the change that causes it.
CREATE TABLE outbox (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    topic           text        NOT NULL,
    dedupe_key      text        NOT NULL,
    payload         text        NOT NULL,
    attempts        integer     NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    created_at      timestamptz NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (topic, dedupe_key)
);
CREATE INDEX outbox_due ON outbox (next_attempt_at);

-- At most one notice of a kind per person and auction: being outbid ten times in a minute is one line, with the latest price.
CREATE TABLE notice (
    user_name  text        NOT NULL,
    auction_id bigint      NOT NULL REFERENCES auction (id),
    kind       text        NOT NULL CHECK (kind IN ('OUTBID', 'WON', 'ITEM_SOLD', 'ITEM_UNSOLD')),
    seq        bigint      NOT NULL,
    price      bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    read_at    timestamptz,
    PRIMARY KEY (user_name, auction_id, kind)
);
