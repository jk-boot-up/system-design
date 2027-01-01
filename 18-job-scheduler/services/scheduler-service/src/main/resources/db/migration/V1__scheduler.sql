-- What should run, and when.
CREATE TABLE job (
    id               uuid PRIMARY KEY,
    tenant           text        NOT NULL,
    name             text        NOT NULL,
    shard            smallint    NOT NULL,
    cron             text,
    zone             text        NOT NULL DEFAULT 'UTC',
    run_at           timestamptz,
    misfire_policy   text        NOT NULL CHECK (misfire_policy IN ('FIRE_ONCE', 'FIRE_ALL', 'SKIP')),
    misfire_grace_ms integer     NOT NULL,
    max_catch_up     integer     NOT NULL,
    allow_overlap    boolean     NOT NULL,
    spread_ms        integer     NOT NULL,
    priority         smallint    NOT NULL,
    state            text        NOT NULL CHECK (state IN ('ACTIVE', 'PAUSED', 'DONE')),
    next_fire_at     timestamptz,
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now(),
    UNIQUE (tenant, name),
    CHECK (cron IS NULL OR run_at IS NULL)
);
-- The only question the schedulers ask: which jobs of my shards are due in the next minute?
CREATE INDEX job_due ON job (shard, next_fire_at) WHERE state = 'ACTIVE' AND next_fire_at IS NOT NULL;

CREATE TABLE job_task (
    job_id          uuid     NOT NULL REFERENCES job ON DELETE CASCADE,
    task_key        text     NOT NULL,
    position        smallint NOT NULL,
    handler         text     NOT NULL,
    payload         jsonb    NOT NULL,
    depends_on      text[]   NOT NULL,
    max_attempts    smallint NOT NULL,
    backoff_base_ms integer  NOT NULL,
    backoff_cap_ms  integer  NOT NULL,
    timeout_ms      integer  NOT NULL,
    PRIMARY KEY (job_id, task_key)
);

-- One firing of a job. The unique key is what makes firing idempotent: the same fire time can be inserted once, whoever tries.
CREATE TABLE job_run (
    id            uuid PRIMARY KEY,
    job_id        uuid        NOT NULL REFERENCES job ON DELETE CASCADE,
    trigger_key   text        NOT NULL,
    scheduled_for timestamptz NOT NULL,
    state         text        NOT NULL CHECK (state IN ('ACTIVE', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'SKIPPED')),
    reason        text,
    created_at    timestamptz NOT NULL DEFAULT clock_timestamp(),
    finished_at   timestamptz,
    UNIQUE (job_id, trigger_key)
);
CREATE INDEX job_run_active ON job_run (job_id) WHERE state = 'ACTIVE';
CREATE INDEX job_run_finished ON job_run (finished_at) WHERE finished_at IS NOT NULL;

-- One task of one run. This table is the queue. Everything a worker needs is copied from the job at firing time, so changing a job never changes a run
-- that has already started.
CREATE TABLE task_run (
    id              uuid PRIMARY KEY,
    run_id          uuid        NOT NULL REFERENCES job_run ON DELETE CASCADE,
    job_name        text        NOT NULL,
    task_key        text        NOT NULL,
    handler         text        NOT NULL,
    payload         jsonb       NOT NULL,
    depends_on      text[]      NOT NULL,
    waiting_on      smallint    NOT NULL,
    state           text        NOT NULL CHECK (state IN ('BLOCKED','READY','RUNNING','SUCCEEDED','FAILED','UPSTREAM_FAILED','CANCELLED')),
    priority        smallint    NOT NULL,
    attempt         smallint    NOT NULL DEFAULT 0,
    max_attempts    smallint    NOT NULL,
    backoff_base_ms integer     NOT NULL,
    backoff_cap_ms  integer     NOT NULL,
    timeout_ms      integer     NOT NULL,
    available_at    timestamptz NOT NULL,
    fencing_token   bigint,
    worker_id       text,
    lease_until     timestamptz,
    started_at      timestamptz,
    finished_at     timestamptz,
    last_error      text,
    UNIQUE (run_id, task_key)
) WITH (fillfactor = 70, autovacuum_vacuum_scale_factor = 0.02, autovacuum_vacuum_cost_delay = 0);
-- Only tasks that can be claimed are in this index, so it stays small however long the history grows.
CREATE INDEX task_run_ready ON task_run (priority, available_at) WHERE state = 'READY';
-- lease_until is deliberately not in the index: a heartbeat then touches no index at all and stays on its page.
CREATE INDEX task_run_running ON task_run (id) WHERE state = 'RUNNING';

CREATE TABLE task_attempt (
    task_run_id   uuid        NOT NULL REFERENCES task_run ON DELETE CASCADE,
    fencing_token bigint      NOT NULL,
    attempt       smallint    NOT NULL,
    worker_id     text        NOT NULL,
    started_at    timestamptz NOT NULL,
    ended_at      timestamptz NOT NULL,
    outcome       text        NOT NULL,
    error         text,
    PRIMARY KEY (task_run_id, fencing_token)
);

-- Grows with every claim in the whole system. A later claim always has a larger number, which is all a fencing token needs.
CREATE SEQUENCE fencing_token;

CREATE TABLE scheduler_node (
    node_id     text PRIMARY KEY,
    alive_until timestamptz NOT NULL
);

-- Who may fire the jobs of a shard. The epoch grows with every change of owner.
CREATE TABLE shard_lease (
    shard       smallint PRIMARY KEY,
    owner       text,
    epoch       bigint      NOT NULL DEFAULT 0,
    lease_until timestamptz NOT NULL DEFAULT '-infinity'
) WITH (fillfactor = 50);
INSERT INTO shard_lease (shard) SELECT generate_series(0, 63);
