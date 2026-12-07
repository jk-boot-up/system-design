-- One database call per block of ids, not per link (ADR 0002). The increment must equal shortener.key-block-size;
-- the service refuses to start otherwise.
CREATE SEQUENCE key_block_seq START 0 MINVALUE 0 INCREMENT 10000;

CREATE TABLE links (
    key               varchar(32) COLLATE "C" PRIMARY KEY,
    target            text        NOT NULL CHECK (length(target) <= 2048),
    redirect_code     smallint    NOT NULL DEFAULT 302 CHECK (redirect_code IN (301, 302)),
    delete_token_hash char(64)    NOT NULL,          -- SHA-256 of the secret returned once at creation
    idempotency_key   varchar(64),
    created_at        timestamptz NOT NULL,
    expires_at        timestamptz,
    deleted_at        timestamptz
);

CREATE UNIQUE INDEX links_idempotency_uq ON links (idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX links_expires_idx ON links (expires_at) WHERE expires_at IS NOT NULL AND deleted_at IS NULL;
