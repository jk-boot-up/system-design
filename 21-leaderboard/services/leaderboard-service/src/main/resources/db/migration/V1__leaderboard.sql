-- PostgreSQL is the truth. Everything in Redis can be thrown away and built again from these tables.
-- Player ids are compared byte by byte (COLLATE "C"), because that is how Redis orders members with equal scores.

CREATE TABLE player (
    id          text COLLATE "C" PRIMARY KEY CHECK (id ~ '^[A-Za-z0-9_-]{1,40}$'),
    current_run uuid,                                   -- the one run that may still hand in a score
    banned_at   timestamptz,
    created_at  timestamptz NOT NULL
);
CREATE INDEX player_banned ON player (id) WHERE banned_at IS NOT NULL;

CREATE TABLE board (
    id        text PRIMARY KEY,
    kind      text NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at   timestamptz NOT NULL,
    closed_at timestamptz                               -- set in the same transaction that writes final_standing
);
CREATE INDEX board_open ON board (ends_at) WHERE closed_at IS NULL;

-- Every score that was handed in. The run id is the idempotency key: a run has one result.
CREATE TABLE submission (
    run_id      uuid PRIMARY KEY,
    player_id   text COLLATE "C" NOT NULL REFERENCES player (id),
    score       bigint NOT NULL CHECK (score BETWEEN 0 AND 2147483647),
    started_at  timestamptz NOT NULL,
    accepted_at timestamptz NOT NULL,
    status      text NOT NULL CHECK (status IN ('RANKED', 'QUARANTINED', 'REJECTED')),
    reason      text
);
CREATE INDEX submission_review ON submission (accepted_at) WHERE status = 'QUARANTINED';

-- The best result per player and board. sort_key = score and time in one number (RankKey), so "best" is simply the largest.
CREATE TABLE board_best (
    board_id  text NOT NULL REFERENCES board (id),
    player_id text COLLATE "C" NOT NULL,
    sort_key  bigint NOT NULL,
    PRIMARY KEY (board_id, player_id)
);
CREATE INDEX board_best_order ON board_best (board_id, sort_key DESC, player_id DESC);

-- What still has to reach Redis. Written in the transaction of the change itself, deleted once it has been applied.
CREATE TABLE projection_outbox (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    shard       int NOT NULL,
    kind        text NOT NULL CHECK (kind IN ('SCORE', 'BAN')),
    player_id   text COLLATE "C" NOT NULL,
    score       bigint,
    achieved_at timestamptz NOT NULL,
    created_at  timestamptz NOT NULL
);

CREATE TABLE final_standing (
    board_id   text NOT NULL REFERENCES board (id),
    place      int NOT NULL,
    player_id  text COLLATE "C" NOT NULL,
    sort_key   bigint NOT NULL,
    medal      text CHECK (medal IN ('GOLD', 'SILVER', 'BRONZE')),
    PRIMARY KEY (board_id, place),
    UNIQUE (board_id, player_id)
);
