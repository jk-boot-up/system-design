-- The page log. One row per page, always its latest state, with the number of its last change.
-- Readers ask "everything of my shard after number n": a log that never grows beyond the number of pages.
CREATE TABLE shard_head (
    shard    int    PRIMARY KEY,
    sequence bigint NOT NULL DEFAULT 0
);

CREATE TABLE page (
    page_id    bigint  PRIMARY KEY,             -- 63-bit hash of the address
    shard      int     NOT NULL REFERENCES shard_head,
    sequence   bigint  NOT NULL,                -- given out under the lock of the shard_head row: commit order = number order
    url        text    NOT NULL UNIQUE,
    title      text    NOT NULL,
    body       text    NOT NULL,
    links      bigint[] NOT NULL DEFAULT '{}',
    crawled_at bigint  NOT NULL,                -- milliseconds; an older crawl never replaces a newer one
    deleted    boolean NOT NULL DEFAULT false
);
CREATE UNIQUE INDEX page_log ON page (shard, sequence);

-- Results of the rank job. A run is visible only when its row in rank_run exists, written last in the same transaction.
CREATE TABLE rank_run (
    version     bigserial   PRIMARY KEY,
    pages       int         NOT NULL,
    links       int         NOT NULL,
    rounds      int         NOT NULL,
    finished_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE page_rank (
    page_id bigint PRIMARY KEY,
    shard   int    NOT NULL,
    rank    double precision NOT NULL           -- PageRank times the number of pages: 1 is average
);
CREATE INDEX page_rank_shard ON page_rank (shard, page_id);
