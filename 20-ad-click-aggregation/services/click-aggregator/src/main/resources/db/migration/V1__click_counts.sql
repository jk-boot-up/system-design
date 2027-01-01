-- Counts per ad and minute of event time, one row for each partition that has clicks of the ad.
-- The partition is part of the key, so two workers never write the same row: no lock waits, no deadlocks, and a split ad needs no second
-- stage. The reader adds the (at most 8) rows.
CREATE TABLE click_minute (
    ad_id            text        NOT NULL,
    window_start     timestamptz NOT NULL,
    source_partition smallint    NOT NULL,
    clicks           bigint      NOT NULL CHECK (clicks > 0),
    spend_micros     bigint      NOT NULL CHECK (spend_micros >= 0),
    PRIMARY KEY (ad_id, window_start, source_partition)
);
CREATE INDEX click_minute_by_time ON click_minute (window_start);

-- The clicks that are not billed, with the reason. Together with click_minute they add up to the raw log.
CREATE TABLE click_rejected_minute (
    ad_id            text        NOT NULL,
    window_start     timestamptz NOT NULL,
    source_partition smallint    NOT NULL,
    reason           text        NOT NULL,
    clicks           bigint      NOT NULL CHECK (clicks > 0),
    PRIMARY KEY (ad_id, window_start, source_partition, reason)
);

-- The place in the log that the counts above reach. Written in the same transaction as the counts: this is what makes them exact.
CREATE TABLE partition_progress (
    source_partition smallint PRIMARY KEY,
    next_offset      bigint      NOT NULL DEFAULT 0,
    epoch            bigint      NOT NULL DEFAULT 0,   -- goes up with every new owner; an old owner can no longer write
    owner            text        NOT NULL DEFAULT '',
    watermark_ms     bigint,                           -- null: this partition was never read
    max_received_ms  bigint,
    updated_at       timestamptz NOT NULL DEFAULT now()
);

-- Records of the raw log that could not be read.
CREATE TABLE poison_record (
    source_partition smallint    NOT NULL,
    log_offset       bigint      NOT NULL,
    error            text        NOT NULL,
    payload          bytea       NOT NULL,
    seen_at          timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (source_partition, log_offset)
);

-- A replay counts a closed range again from the raw log. Its rows are new rows with the id of the run; nothing is overwritten.
CREATE TABLE replay_run (
    run_id       bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    range_start  timestamptz NOT NULL,
    range_end    timestamptz NOT NULL,
    status       text        NOT NULL CHECK (status IN ('RUNNING', 'HELD', 'PUBLISHED', 'FAILED')),
    reason       text        NOT NULL,
    raw_records  bigint      NOT NULL DEFAULT 0,
    clicks_before bigint     NOT NULL DEFAULT 0,       -- what readers saw for the range when the run finished
    clicks_after  bigint     NOT NULL DEFAULT 0,
    started_at   timestamptz NOT NULL DEFAULT now(),
    finished_at  timestamptz,
    CHECK (range_start < range_end)
);

CREATE TABLE replay_minute (
    run_id       bigint      NOT NULL REFERENCES replay_run ON DELETE CASCADE,
    ad_id        text        NOT NULL,
    window_start timestamptz NOT NULL,
    clicks       bigint      NOT NULL CHECK (clicks > 0),
    spend_micros bigint      NOT NULL,
    PRIMARY KEY (run_id, ad_id, window_start)
);

CREATE TABLE replay_rejected_minute (
    run_id       bigint      NOT NULL REFERENCES replay_run ON DELETE CASCADE,
    ad_id        text        NOT NULL,
    window_start timestamptz NOT NULL,
    reason       text        NOT NULL,
    clicks       bigint      NOT NULL CHECK (clicks > 0),
    PRIMARY KEY (run_id, ad_id, window_start, reason)
);

-- Which run readers use for a minute. No row: the live counts. Publishing a run is a change of at most a few thousand small rows here, in one
-- transaction, so a reader sees all of the old numbers or all of the new ones.
CREATE TABLE published_minute (
    window_start timestamptz PRIMARY KEY,
    run_id       bigint NOT NULL REFERENCES replay_run
);

-- The one place that knows which numbers are in force. Every reader goes through these views.
CREATE VIEW ad_minute AS
SELECT m.ad_id, m.window_start, sum(m.clicks)::bigint AS clicks, sum(m.spend_micros)::bigint AS spend_micros, 'STREAM' AS source
  FROM click_minute m
 WHERE NOT EXISTS (SELECT FROM published_minute p WHERE p.window_start = m.window_start)
 GROUP BY m.ad_id, m.window_start
UNION ALL
SELECT r.ad_id, r.window_start, r.clicks, r.spend_micros, 'REPLAY'
  FROM replay_minute r JOIN published_minute p ON p.window_start = r.window_start AND p.run_id = r.run_id;

CREATE VIEW ad_rejected_minute AS
SELECT m.ad_id, m.window_start, m.reason, sum(m.clicks)::bigint AS clicks, 'STREAM' AS source
  FROM click_rejected_minute m
 WHERE NOT EXISTS (SELECT FROM published_minute p WHERE p.window_start = m.window_start)
 GROUP BY m.ad_id, m.window_start, m.reason
UNION ALL
SELECT r.ad_id, r.window_start, r.reason, r.clicks, 'REPLAY'
  FROM replay_rejected_minute r JOIN published_minute p ON p.window_start = r.window_start AND p.run_id = r.run_id;
