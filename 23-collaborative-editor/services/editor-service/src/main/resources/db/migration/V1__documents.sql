-- One row per document. Locking this row is what puts the updates of a document in one order.
CREATE TABLE document (
    id              uuid        PRIMARY KEY,
    title           text        NOT NULL CHECK (length(title) BETWEEN 1 AND 200),
    owner           text        NOT NULL,
    head_seq        bigint      NOT NULL DEFAULT 0,          -- sequence number of the newest update
    snapshot_seq    bigint      NOT NULL DEFAULT 0,          -- sequence number of the newest snapshot
    next_site       integer     NOT NULL DEFAULT 1,          -- site 0 is the start of the document
    access_version  integer     NOT NULL DEFAULT 0,          -- raised by every change of a role, so that open sessions check again
    idempotency_key text        NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (owner, idempotency_key),
    CHECK (snapshot_seq <= head_seq)
);

CREATE TABLE document_member (
    document_id uuid NOT NULL REFERENCES document ON DELETE CASCADE,
    user_id     text NOT NULL,
    role        text NOT NULL CHECK (role IN ('VIEWER', 'EDITOR', 'OWNER')),
    PRIMARY KEY (document_id, user_id)
);
CREATE INDEX document_member_by_user ON document_member (user_id);

-- A site is one open editor. Its number is part of the name of every character it types, so nobody else may use it.
CREATE TABLE document_site (
    document_id uuid    NOT NULL REFERENCES document ON DELETE CASCADE,
    site        integer NOT NULL,
    user_id     text    NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (document_id, site)
);

CREATE TABLE document_update (
    document_id  uuid        NOT NULL REFERENCES document ON DELETE CASCADE,
    seq          bigint      NOT NULL,
    site         integer     NOT NULL,
    from_counter integer     NOT NULL,
    next_counter integer     NOT NULL,
    body         bytea       NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (document_id, seq),
    UNIQUE (document_id, site, from_counter),                -- the last line of defence against storing the same typing twice
    CHECK (next_counter > from_counter)
);

CREATE TABLE document_snapshot (
    document_id uuid        NOT NULL REFERENCES document ON DELETE CASCADE,
    seq         bigint      NOT NULL,
    body        bytea       NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (document_id, seq)
);
