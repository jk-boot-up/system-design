CREATE TABLE videos (
    id            uuid PRIMARY KEY,
    owner_id      text        NOT NULL,
    title         text        NOT NULL,
    status        text        NOT NULL CHECK (status IN ('UPLOADING','QUEUED','PROCESSING','READY','FAILED')),
    source_bytes  bigint,
    width         int,
    height        int,
    duration_s    double precision,
    renditions    text,                         -- comma-separated names, e.g. 240p,360p,720p
    attempts      int         NOT NULL DEFAULT 0,
    lease_until   timestamptz,
    error         text,
    created_at    timestamptz NOT NULL,
    updated_at    timestamptz NOT NULL
);
CREATE INDEX videos_work ON videos (created_at) WHERE status IN ('QUEUED','PROCESSING');
CREATE INDEX videos_owner ON videos (owner_id, created_at DESC);
