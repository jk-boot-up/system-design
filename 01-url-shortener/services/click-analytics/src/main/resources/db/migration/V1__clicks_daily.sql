-- One row per link per UTC day. Click events are folded into it in batches; the raw events live on Kafka (retention) only.
CREATE TABLE clicks_daily (
    key    varchar(32) COLLATE "C" NOT NULL,
    day    date   NOT NULL,
    clicks bigint NOT NULL CHECK (clicks >= 0),
    PRIMARY KEY (key, day)
);
