-- One row per distinct normalised query: an exponentially decayed counter (score halves every half-life) and the raw total.
CREATE TABLE query_counts (
    query      text PRIMARY KEY,
    score      double precision NOT NULL,    -- decayed popularity as of updated_at
    total      bigint           NOT NULL,
    updated_at timestamptz      NOT NULL
);
CREATE INDEX query_counts_updated ON query_counts (updated_at);

CREATE TABLE blocked_terms (
    term       text PRIMARY KEY,
    added_by   text        NOT NULL,
    created_at timestamptz NOT NULL
);
