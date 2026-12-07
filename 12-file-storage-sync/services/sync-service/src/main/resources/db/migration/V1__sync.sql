-- One row per user: its lock serialises that user's commits, so the change journal has a gap-free, commit-ordered sequence.
CREATE TABLE accounts (
    owner      text PRIMARY KEY,
    cursor     bigint      NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL
);

-- Content-addressed chunks, stored once for everybody (hash = SHA-256 of the bytes).
CREATE TABLE chunks (
    hash         char(64) PRIMARY KEY,
    size         int         NOT NULL,
    created_at   timestamptz NOT NULL,
    last_used_at timestamptz NOT NULL
);

-- Proof of possession: a user may reference or download a chunk only after uploading its bytes themselves.
CREATE TABLE owner_chunks (
    owner text     NOT NULL,
    hash  char(64) NOT NULL REFERENCES chunks (hash) ON DELETE CASCADE,
    PRIMARY KEY (owner, hash)
);

CREATE TABLE files (
    id               uuid PRIMARY KEY,
    owner            text        NOT NULL,
    path             text        NOT NULL,
    current_version  int         NOT NULL,
    deleted          boolean     NOT NULL,
    size             bigint      NOT NULL,
    manifest_hash    char(64)    NOT NULL,
    updated_at       timestamptz NOT NULL,
    UNIQUE (owner, path)
);

CREATE TABLE versions (
    file_id       uuid        NOT NULL REFERENCES files (id) ON DELETE CASCADE,
    version       int         NOT NULL,
    size          bigint      NOT NULL,
    manifest_hash char(64)    NOT NULL,
    hashes        text[]      NOT NULL,       -- ordered chunk hashes: the manifest
    sizes         int[]       NOT NULL,
    deleted       boolean     NOT NULL,
    device        text        NOT NULL,
    created_at    timestamptz NOT NULL,
    PRIMARY KEY (file_id, version)
);
CREATE INDEX versions_hashes ON versions USING gin (hashes);

CREATE TABLE changes (
    owner         text        NOT NULL,
    seq           bigint      NOT NULL,
    path          text        NOT NULL,
    version       int         NOT NULL,
    deleted       boolean     NOT NULL,
    size          bigint      NOT NULL,
    manifest_hash char(64)    NOT NULL,
    created_at    timestamptz NOT NULL,
    PRIMARY KEY (owner, seq)
);
